package abs.e2e;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Read-only, test-only observations dispatched through MCTest's server thread. */
public final class RuntimeProbe {
    private static Object call(Object value,String method) throws Exception {return value.getClass().getMethod(method).invoke(value);}
    private static String q(Object value) {return "\""+String.valueOf(value).replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r")+"\"";}
    public static void start(Thread serverThread) {start(serverThread,false);}
    public static void startClient(Thread renderThread) {start(renderThread,true);}
    private static String clientSnapshot(Class<?> bridge,String nonce) throws Exception {
        Object mc=bridge.getMethod("mc").invoke(null),options=mc.getClass().getField("options").get(mc),screen=mc.getClass().getField("screen").get(mc),access=null;
        if(screen!=null && (screen.getClass().getSimpleName().equals("SpeakerConfigScreen")||screen.getClass().getSimpleName().equals("AudioControllerConfigScreen"))) {
            var field=screen.getClass().getDeclaredField("access");field.setAccessible(true);access=field.get(screen);
        }
        Object window=call(mc,"getWindow");
        return "{\"nonce\":"+q(nonce)+",\"screen\":"+(screen==null?"null":q(screen.getClass().getSimpleName()))
            +",\"simulationDistance\":"+call(call(options,"simulationDistance"),"get")+",\"renderDistance\":"+call(call(options,"renderDistance"),"get")
            +",\"maxFps\":"+call(call(options,"framerateLimit"),"get")+",\"guiScale\":"+call(window,"getGuiScale")
            +",\"windowWidth\":"+call(window,"getWidth")+",\"windowHeight\":"+call(window,"getHeight")
            +",\"accessReady\":"+(access!=null)+",\"canConfigure\":"+(access==null?"null":call(access,"canConfigure"))+"}";
    }
    private static void start(Thread serverThread,boolean client) {
        Thread probe=new Thread(()->{
            String previous="";
            while(serverThread.isAlive()) {
                try {
                    Path request=Path.of("runtime-probe.request");
                    if(Files.exists(request)) {
                        String nonce=Files.readString(request).trim();
                        if(!nonce.equals(previous)) {
                            previous=nonce;String result;
                            try {
                                Class<?> bridge=Class.forName(client?"com.coolerpromc.mctest.rpc.ClientThread":"com.coolerpromc.mctest.dedicated.ServerThread",true,serverThread.getContextClassLoader());
                                Supplier<String> read=()->{
                                    try {
                                        if(client)return clientSnapshot(bridge,nonce);
                                        Object server=bridge.getMethod("server").invoke(null),players=call(server,"getPlayerList"),level=call(server,"overworld");
                                        StringBuilder dimensions=new StringBuilder();
                                        for(Object dimension:(Iterable<?>)call(server,"getAllLevels")) {if(dimensions.length()>0)dimensions.append(',');dimensions.append(q(call(call(dimension,"dimension"),"location")));}
                                        return "{\"nonce\":"+q(nonce)+",\"viewDistance\":"+call(players,"getViewDistance")+",\"simulationDistance\":"+call(players,"getSimulationDistance")
                                            +",\"raining\":"+call(level,"isRaining")+",\"thundering\":"+call(level,"isThundering")+",\"dayTime\":"+call(level,"getDayTime")
                                            +",\"difficulty\":"+q(call(level,"getDifficulty"))+",\"generator\":"+q(call(call(level,"getChunkSource"),"getGenerator").getClass().getName())
                                            +",\"structures\":"+call(call(call(server,"getWorldData"),"worldGenOptions"),"generateStructures")+",\"dimensions\":["+dimensions+"]}";
                                    } catch(Exception error) {throw new CompletionException(error);}
                                };
                                result=String.valueOf(((CompletableFuture<?>)bridge.getMethod("call",Supplier.class).invoke(null,read)).get(5,TimeUnit.SECONDS));
                            } catch(Exception error) {result="{\"nonce\":"+q(nonce)+",\"error\":"+q(error.toString())+"}";}
                            Path temp=Path.of("runtime-probe.json.tmp");Files.writeString(temp,result+"\n");Files.move(temp,Path.of("runtime-probe.json"),StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                    Thread.sleep(50);
                }catch(Exception error) {error.printStackTrace();return;}
            }
        },"e2e-runtime-probe");
        probe.setDaemon(true);probe.start();
    }
}
