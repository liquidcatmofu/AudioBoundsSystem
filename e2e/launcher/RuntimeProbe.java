package abs.e2e;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Read-only, test-only observations dispatched through MCTest's game threads. */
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
    private static final String ABS="io.github.liquidcatmofu.abs.";
    private static Object field(Object owner,String name) throws ReflectiveOperationException {
        Class<?> type=owner instanceof Class<?> cls?cls:owner.getClass();
        var field=type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner instanceof Class<?>?null:owner);
    }

    private static CompletableFuture<String> clientAudio(Class<?> bridge,String nonce) throws Exception {
        Object mc=bridge.getMethod("mc").invoke(null);
        ClassLoader loader=mc.getClass().getClassLoader();
        Object level=mc.getClass().getField("level").get(mc);
        Object manager=field(loader.loadClass(ABS+"client.audio.SpeakerAudioManager"),"INSTANCE");
        Object subtitle=field(loader.loadClass(ABS+"client.subtitle.SubtitleOverlayManager"),"INSTANCE");
        Class<?> store=loader.loadClass(ABS+"client.sound.ABSDynamicSoundStore");
        Object soundManager=call(mc,"getSoundManager");
        Object engine=field(soundManager,"soundEngine");
        Object options=mc.getClass().getField("options").get(mc);
        Class<?> soundSource=loader.loadClass("net.minecraft.sounds.SoundSource");
        var volume=options.getClass().getMethod("getSoundSourceVolume",soundSource);
        Map<?,?> channels=(Map<?,?>)field(engine,"instanceToChannel");
        Class<?> speakerClass=loader.loadClass(ABS+"client.sound.ABSSpeakerSoundInstance");
        Map<?,?> sources=(Map<?,?>)field(manager,"activeSources");
        var absChannels=channels.entrySet().stream().filter(entry->speakerClass.isInstance(entry.getKey())).toList();
        if(absChannels.size()>1 || sources.size()>1)throw new IllegalStateException("Audio PoC expects at most one speaker");
        Object instance=sources.values().stream().findFirst().orElse(null);
        Object resource=instance==null?null:call(instance,"getDynamicResourceLoc");
        Object offset=resource==null?null:((Map<?,?>)field(store,"PLAYBACK_STARTS")).get(resource);
        boolean loaded=(boolean)field(engine,"loaded");
        String base="{\"nonce\":"+q(nonce)+",\"dimension\":"+(level==null?"null":q(call(call(level,"dimension"),"location")))
            +",\"engineLoaded\":"+loaded+",\"activeSources\":"+sources.size()
            +",\"downloads\":"+((Map<?,?>)field(manager,"downloads")).size()
            +",\"clientTransfers\":"+((Map<?,?>)field(manager,"transfers")).size()
            +",\"dynamicResources\":"+((Map<?,?>)field(store,"STORE")).size()
            +",\"channels\":"+absChannels.size()+",\"soundManagerActive\":"+(instance!=null && (boolean)soundManager.getClass().getMethod("isActive",loader.loadClass("net.minecraft.client.resources.sounds.SoundInstance")).invoke(soundManager,instance))
            +",\"startOffsetSeconds\":"+(offset==null?"null":field(offset,"offsetSeconds"))
            +",\"gain\":"+(instance==null?"null":call(instance,"getVolume"))
            +",\"masterVolume\":"+volume.invoke(options,field(soundSource,"MASTER"))
            +",\"blocksVolume\":"+volume.invoke(options,field(soundSource,"BLOCKS"))
            +",\"subtitle\":"+q(call(subtitle,"getSubtitle"))+",\"subtitleTicks\":"+field(subtitle,"ticksRemaining");
        if(!loaded)return CompletableFuture.completedFuture(base+"}");
        CompletableFuture<String> result=new CompletableFuture<>();
        Object handle=absChannels.isEmpty()?null:absChannels.get(0).getValue();
        Object channelAccess=field(engine,"channelAccess");
        Object library=field(engine,"library");
        Class<?> al=loader.loadClass("org.lwjgl.openal.AL10");
        var getInteger=al.getMethod("alGetSourcei",int.class,int.class);
        var getFloat=al.getMethod("alGetSourcef",int.class,int.class);
        // Run native queries and pool inspection on Minecraft's audio executor.
        channelAccess.getClass().getMethod("executeOnChannels",Consumer.class).invoke(channelAccess,(Consumer<Object>)ignored->{
            try {
                Object channel=handle==null?null:field(handle,"channel");
                Object state=null,seconds=null;
                if(channel!=null){
                    int source=(int)field(channel,"source");
                    state=getInteger.invoke(null,source,0x1010); // AL_SOURCE_STATE
                    seconds=getFloat.invoke(null,source,0x1024); // AL_SEC_OFFSET
                }
                Object pool=field(library,"streamingChannels");
                var used=pool.getClass().getMethod("getUsedCount");
                used.setAccessible(true);
                result.complete(base+",\"openAlState\":"+state+",\"openAlSeconds\":"+seconds
                    +",\"audioDevice\":"+q(call(library,"getCurrentDeviceName"))
                    +",\"streamingChannelsUsed\":"+used.invoke(pool)+"}");
            } catch(Exception error) {result.completeExceptionally(error);}
        });
        return result;
    }

    private static String serverAudio(Class<?> bridge,String nonce) throws Exception {
        Object server=bridge.getMethod("server").invoke(null),level=call(server,"overworld");
        ClassLoader loader=server.getClass().getClassLoader();
        Class<?> posType=loader.loadClass("net.minecraft.core.BlockPos");
        Object pos=posType.getConstructor(int.class,int.class,int.class).newInstance(0,-60,0);
        Object speaker=level.getClass().getMethod("getBlockEntity",posType).invoke(level,pos);
        Object active=field(loader.loadClass(ABS+"server.AudioTransferService"),"activeTransfers");
        Object tokens=field(loader.loadClass(ABS+"server.TokenStore"),"store");
        int count;
        synchronized(active){count=((Map<?,?>)field(active,"byToken")).size();}
        long tick=(long)call(level,"getGameTime");
        long end=speaker==null?-1L:(long)field(speaker,"playbackEndsAtTick");
        return "{\"nonce\":"+q(nonce)+",\"dimension\":\"minecraft:overworld\",\"position\":[0,-60,0]"
            +",\"playing\":"+(speaker!=null && (boolean)field(speaker,"playing"))
            +",\"content\":"+(speaker==null?"null":q(call(speaker,"getAudioFile")))
            +",\"startedAtNanos\":"+(speaker==null?-1L:field(speaker,"playbackStartedAtNanos"))
            +",\"remainingTicks\":"+Math.max(0,end-tick)+",\"activeTransfers\":"+count
            +",\"outstandingTokens\":"+((Map<?,?>)tokens).size()+"}";
    }

    private static void start(Thread serverThread,boolean client) {
        Thread probe=new Thread(()->{
            String previous="";
            while(serverThread.isAlive()) {
                try {
                    Path request=Path.of("runtime-probe.request");
                    if(Files.exists(request)) {
                        String requestText=Files.readString(request).trim();
                        boolean audio=requestText.endsWith(" audio");
                        String nonce=audio?requestText.substring(0,requestText.length()-6):requestText;
                        if(!nonce.equals(previous)) {
                            previous=nonce;String result;
                            try {
                                Class<?> bridge=Class.forName(client?"com.coolerpromc.mctest.rpc.ClientThread":"com.coolerpromc.mctest.dedicated.ServerThread",true,serverThread.getContextClassLoader());
                                Supplier<Object> read=()->{
                                    try {
                                        if(audio)return client?clientAudio(bridge,nonce):serverAudio(bridge,nonce);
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
                                Object snapshot=((CompletableFuture<?>)bridge.getMethod("call",Supplier.class).invoke(null,read)).get(5,TimeUnit.SECONDS);
                                if(snapshot instanceof CompletableFuture<?> pending)snapshot=pending.get(2,TimeUnit.SECONDS);
                                result=String.valueOf(snapshot);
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
