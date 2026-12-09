package abs.e2e;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only launcher, never part of a Mod source set or production artifact. */
public final class ServerLauncher {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Missing delegate main class");
        AtomicReference<Thread> server = new AtomicReference<>();
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();
        long startupDeadline = System.nanoTime() + Long.getLong("abs.e2e.startupTimeoutMillis", 120_000L) * 1_000_000L;
        Thread observer = new Thread(() -> {
            while (server.get() == null && System.nanoTime() < startupDeadline) {
                for (Thread thread : Thread.getAllStackTraces().keySet()) {
                    if (thread.getName().equals("Server thread")) {
                        Thread.UncaughtExceptionHandler previous = thread.getUncaughtExceptionHandler();
                        thread.setUncaughtExceptionHandler((failed, error) -> {
                            serverFailure.set(error);
                            if (previous != null) previous.uncaughtException(failed, error);
                        });
                        server.compareAndSet(null, thread);
                    }
                }
                try { Thread.sleep(5); } catch (InterruptedException error) { return; }
            }
        }, "abs-e2e-server-observer");
        observer.setDaemon(true);
        observer.start();
        try {
            Class.forName(args[0]).getMethod("main", String[].class)
                    .invoke(null, (Object) Arrays.copyOfRange(args, 1, args.length));
        } catch (InvocationTargetException error) {
            error.getCause().printStackTrace();
            System.exit(1);
        }
        while (server.get() == null && System.nanoTime() < startupDeadline) Thread.sleep(5);
        if (server.get() == null) {
            System.err.println("ABS E2E: delegate returned without starting a Server thread");
            System.exit(1);
        }
        server.get().join(Long.getLong("abs.e2e.maxServerMillis", 600_000L));
        if (server.get().isAlive()) {
            System.err.println("ABS E2E: Server thread exceeded maximum lifetime");
            System.exit(124);
        }
        // Record residual infrastructure threads before exiting. Never declare success
        // merely because a world-save message appeared: the actual server thread ended.
        StringBuilder dump = new StringBuilder("Server thread terminated; delegate main returned.\n");
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            Thread thread = entry.getKey();
            if (thread != Thread.currentThread() && !thread.isDaemon()) {
                dump.append(thread.getName()).append(" ").append(thread.getState()).append('\n');
                for (StackTraceElement frame : entry.getValue()) dump.append("  ").append(frame).append('\n');
            }
        }
        Files.writeString(Path.of("post-server-threads.txt"), dump);
        System.out.println("ABS E2E: server thread terminated, delegate returned; launcher exiting");
        System.exit(serverFailure.get() == null ? 0 : 1);
    }
}
