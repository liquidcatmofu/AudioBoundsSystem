package abs.e2e;

public final class Delegate {
    public static void main(String[] args) {
        if (args[0].equals("no-server")) return;
        new Thread(() -> {
            try { Thread.sleep(args[0].equals("hang") ? 10_000 : 200); }
            catch (InterruptedException error) { throw new RuntimeException(error); }
            if (args[0].equals("fail")) throw new IllegalStateException("server failed");
        }, "Server thread").start();
        new Thread(() -> {
            try { Thread.sleep(60_000); } catch (InterruptedException ignored) { }
        }, "simulated-infrastructure-worker").start();
    }
}
