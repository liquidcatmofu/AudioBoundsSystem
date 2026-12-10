package abs.e2e;
/** Enables read-only render-thread observations; does not replace client exit policy. */
public final class ClientLauncher {
    public static void main(String[] args) throws Exception {
        Thread observer=new Thread(()->{
            long deadline=System.nanoTime()+180_000_000_000L;
            while(System.nanoTime()<deadline) {
                for(Thread thread:Thread.getAllStackTraces().keySet())if(thread.getName().equals("Render thread")){RuntimeProbe.startClient(thread);return;}
                try{Thread.sleep(20);}catch(InterruptedException error){return;}
            }
        },"e2e-client-observer");observer.setDaemon(true);observer.start();
        try {Class.forName(args[0]).getMethod("main",String[].class).invoke(null,(Object)java.util.Arrays.copyOfRange(args,1,args.length));}
        catch(java.lang.reflect.InvocationTargetException error){error.getCause().printStackTrace();System.exit(1);}
    }
}
