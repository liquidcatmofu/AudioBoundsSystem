package abs.e2e;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.StackTrace;
import jdk.jfr.consumer.*;

/** Test-only main. Unknown leaks fail, even after the Minecraft server stops. */
public final class ServerLauncher {
    @Name("abs.e2e.AudioTransferBoundary")
    @StackTrace(false)
    static final class AudioTransferBoundary extends Event {
        String window;
        String phase;
    }

    static void markAudioTransferBoundary(String window, String phase) {
        if (!window.matches("[a-z][a-z0-9-]{0,31}") || !Set.of("begin", "end").contains(phase)) {
            throw new IllegalArgumentException("Invalid audio transfer boundary");
        }
        var marker = new AudioTransferBoundary();
        if (!marker.isEnabled()) throw new IllegalStateException("Audio transfer recording is disabled");
        marker.window = window;
        marker.phase = phase;
        marker.commit();
    }

    private static String eventTime(Instant time) {
        return quote(Long.toString(Math.addExact(Math.multiplyExact(time.getEpochSecond(), 1_000_000_000L), time.getNano())));
    }

    private static final AtomicReference<Thread> server = new AtomicReference<>();
    private static final AtomicReference<Throwable> failure = new AtomicReference<>();
    private static boolean returned, ended, requested;
    private static List<String> unknown = new ArrayList<>();
    private static List<Long> known = new ArrayList<>();
    private static String quote(String value) {
        if (value == null) return "null";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }
    private static void finish(int code) throws Exception {
        Files.writeString(Path.of("server-lifecycle.json"), "{\"pid\":" + ProcessHandle.current().pid()
            + ",\"normalStopRequested\":" + requested + ",\"serverThreadEnded\":" + ended
            + ",\"delegateReturned\":" + returned + ",\"exitCode\":" + code
            + ",\"failure\":" + quote(failure.get() == null ? null : failure.get().toString())
            + ",\"knownTransformerThreadIds\":" + known + ",\"unknownThreads\":["
            + String.join(",", unknown.stream().map(ServerLauncher::quote).toList()) + "]}\n");
        System.out.println("ABS E2E: server lifecycle exit=" + code + " unknownThreads=" + unknown);
        System.exit(code);
    }
    static String audioRead(RecordedEvent event) {
        long bytes = event.getLong("bytesRead");
        String raw = event.getString("path");
        if (bytes <= 0 || raw == null) return null;
        // Windows JFR may report extended paths which Path.of rejects.
        String path = "/" + raw.replace('\\', '/');
        String file = path.substring(path.lastIndexOf('/') + 1);
        if (!file.endsWith(".ogg") && !"abs-audio-transfer".equals(event.getThread().getJavaName())) return null;
        var stack = event.getStackTrace();
        var frames = stack == null ? List.<String>of() : stack.getFrames().stream()
                .map(f -> f.getMethod().getType().getName() + "." + f.getMethod().getName()).toList();
        String abs = "io.github.liquidcatmofu.abs.";
        boolean transfer = frames.contains(abs + "server.AudioTransferService.readAudio");
        if (!transfer && !path.endsWith("/abs_cache/" + file)) return null;
        String thread = event.getThread().getJavaName();
        String kind = transfer && "abs-audio-transfer".equals(thread) ? "transfer"
                : frames.contains(abs + "audio.AudioContent.hasOggHeader") && !transfer
                ? (frames.contains(abs + "blockentity.SpeakerBlockEntity.startTrack") ? "start" : "header")
                : "unexpected";
        return "{\"file\":" + quote(file) + ",\"kind\":" + quote(kind)
                + ",\"thread\":" + quote(thread) + ",\"start\":" + eventTime(event.getStartTime())
                + ",\"end\":" + eventTime(event.getEndTime()) + ",\"bytes\":" + bytes + "}";
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Missing delegate main class");
        try (Recording recording = new Recording()) {
            recording.enable("jdk.ThreadStart").withStackTrace();
            boolean audioReads=Boolean.getBoolean("abs.e2e.audioFileReads");
            if(audioReads)recording.enable(AudioTransferBoundary.class).withoutThreshold();
            recording.setMaxSize(16 * 1024 * 1024); recording.start();
            long deadline = System.nanoTime() + Long.getLong("abs.e2e.startupTimeoutMillis", 120_000L) * 1_000_000L;
            Thread observer = new Thread(() -> {
                while (server.get() == null && System.nanoTime() < deadline) {
                    for (Thread thread : Thread.getAllStackTraces().keySet()) if (thread.getName().equals("Server thread")) {
                        Thread.UncaughtExceptionHandler previous = thread.getUncaughtExceptionHandler();
                        thread.setUncaughtExceptionHandler((failed,error) -> {failure.set(error); if(previous!=null) previous.uncaughtException(failed,error);});
                        if(server.compareAndSet(null,thread)){
                            if(audioReads)recording.enable("jdk.FileRead").withThreshold(java.time.Duration.ZERO).withStackTrace();
                            RuntimeProbe.start(thread);
                        }
                    }
                    try { Thread.sleep(5); } catch (InterruptedException error) { return; }
                }
            }, "e2e-server-observer");
            observer.setDaemon(true); observer.start();
            try {
                Class.forName(args[0]).getMethod("main",String[].class).invoke(null,(Object)Arrays.copyOfRange(args,1,args.length));
                returned = true;
            } catch (InvocationTargetException error) {failure.set(error.getCause()); error.getCause().printStackTrace(); finish(1);}
            while(server.get()==null && System.nanoTime()<deadline) Thread.sleep(5);
            if(server.get()==null) {finish(1); return;}
            server.get().join(Long.getLong("abs.e2e.maxServerMillis",600_000L));
            ended=!server.get().isAlive();
            if(!ended) {finish(124); return;}
            Path marker=Path.of("stop-requested");
            requested=Files.exists(marker) && Files.readString(marker).trim().equals(Long.toString(ProcessHandle.current().pid()));
            recording.stop(); recording.dump(Path.of("thread-origins.jfr"));
            Map<Long,List<String>> origins=new HashMap<>();
            var transferReads=new ArrayList<String>();
            var transferBoundaries=new ArrayList<String>();
            for(RecordedEvent event:RecordingFile.readAllEvents(Path.of("thread-origins.jfr"))) {
                if(audioReads && event.getEventType().getName().equals("abs.e2e.AudioTransferBoundary")){
                    if(transferBoundaries.size()>=32)throw new IllegalStateException("Too many audio transfer boundaries");
                    transferBoundaries.add("{\"window\":"+quote(event.getString("window"))+",\"phase\":"
                        +quote(event.getString("phase"))+",\"at\":"+eventTime(event.getStartTime())+"}");
                    continue;
                }
                if(audioReads && event.getEventType().getName().equals("jdk.FileRead")){
                    String read = audioRead(event);
                    if (read != null) {
                        if (transferReads.size() >= 4096) throw new IllegalStateException("Too many audio reads");
                        transferReads.add(read);
                    }
                    continue;
                }
                if(!event.getEventType().getName().equals("jdk.ThreadStart")) continue;
                RecordedThread thread=event.getThread("thread");RecordedStackTrace trace=event.getStackTrace();
                if(thread==null||trace==null||trace.isTruncated()) continue;
                origins.put(thread.getJavaThreadId(),trace.getFrames().stream().map(f->f.getMethod().getType().getName()+"."+f.getMethod().getName()).toList());
            }
            if(audioReads)Files.writeString(Path.of("audio-transfer-reads.json"),
                "{\"boundaries\":["+String.join(",",transferBoundaries)+"],\"reads\":["+String.join(",",transferReads)+"]}\n");
            StringBuilder dump=new StringBuilder("Server thread terminated; delegate main returned.\n");
            for(var entry:Thread.getAllStackTraces().entrySet()) {
                Thread thread=entry.getKey(); if(thread==Thread.currentThread()) continue;
                List<String> origin=origins.getOrDefault(thread.getId(),List.of());
                String creator=origin.stream().filter(f->!f.startsWith("java.")&&!f.startsWith("jdk.")&&!f.startsWith("sun.")&&!f.startsWith("com.sun.")).findFirst().orElse("");
                boolean absOwned=creator.startsWith("io.github.liquidcatmofu.abs.")
                    || Arrays.stream(entry.getValue()).anyMatch(f->f.getClassName().startsWith("io.github.liquidcatmofu.abs."))
                    || thread.getName().toLowerCase(Locale.ROOT).startsWith("abs-");
                var stack=Arrays.asList(entry.getValue());
                boolean idleJdkService=thread.isDaemon() && (
                    (origin.contains("sun.net.www.http.KeepAliveCache.put") && stack.stream().anyMatch(f->
                        f.getClassName().equals("sun.net.www.http.KeepAliveCache") && f.getMethodName().equals("run")))
                    || (origin.contains("java.lang.ProcessHandleImpl.completion") && stack.stream().anyMatch(f->
                        f.getClassName().equals("java.util.concurrent.ThreadPoolExecutor") && f.getMethodName().equals("getTask"))));
                if(thread.isDaemon()&&(!absOwned||idleJdkService)) {dump.append("RUNTIME_DAEMON ").append(thread.getName()).append(" creator=").append(creator).append('\n');continue;}
                boolean transformer=!absOwned && (origin.contains("dev.architectury.transformer.transformers.classpath.ReadClasspathProviderImpl.read")
                    || (origin.contains("dev.architectury.transformer.shadowed.impl.dev.architectury.tinyremapper.TinyRemapper.readClassAsync")
                        && origin.contains("dev.architectury.transformer.handler.TinyRemapperPreparedTransformerHandler.prepare")))
                    && Arrays.stream(entry.getValue()).anyMatch(f->f.getClassName().equals("java.util.concurrent.ThreadPoolExecutor")&&f.getMethodName().equals("getTask"));
                if(transformer) known.add(thread.getId()); else unknown.add(thread.getName()+"#"+thread.getId());
                dump.append(transformer?"KNOWN_TRANSFORMER ":"UNKNOWN ").append(thread.getName()).append(" daemon=").append(thread.isDaemon()).append('\n');
                for(var frame:entry.getValue()) dump.append("  ").append(frame).append('\n');
                dump.append("  CREATION: ").append(origin).append('\n');
            }
            Files.writeString(Path.of("post-server-threads.txt"),dump);
            finish(requested && returned && ended && failure.get()==null && unknown.isEmpty()?0:1);
        }
    }
}
