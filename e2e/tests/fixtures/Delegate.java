package abs.e2e;

public final class Delegate {
    public static void main(String[] args) {
        if (args[0].equals("no-server")) return;
        if (!args[0].equals("no-stop")) try { java.nio.file.Files.writeString(java.nio.file.Path.of("stop-requested"),Long.toString(ProcessHandle.current().pid())); } catch (Exception error) {throw new RuntimeException(error);}
        new Thread(() -> {
            try { Thread.sleep(args[0].equals("hang") ? 10_000 : 200); }
            catch (InterruptedException error) { throw new RuntimeException(error); }
            if (args[0].equals("fail")) throw new IllegalStateException("server failed");
        }, "Server thread").start();
        if(args[0].equals("known")) dev.architectury.transformer.transformers.classpath.ReadClasspathProviderImpl.read();
        if(args[0].equals("known-remapper")) io.github.liquidcatmofu.abs.fixture.AbsLeak.libraryWorker();
        if(args[0].equals("unknown")) new Thread(()->{try{Thread.sleep(60_000);}catch(InterruptedException ignored){}},"pool-2-thread-1").start();
        if(args[0].equals("abs-daemon")) io.github.liquidcatmofu.abs.fixture.AbsLeak.start();
        if(args[0].equals("main-fail")) throw new IllegalStateException("delegate failed");
    }
}
