package abs.e2e;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.Map;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Test-only observations and isolated fixture setup dispatched through MCTest's game threads. */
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

    private record AudioSource(String renderJson, Object handle) {}

    private static String position(Object pos) throws Exception {
        return "["+call(pos,"getX")+","+call(pos,"getY")+","+call(pos,"getZ")+"]";
    }

    private static String vector(Object value) throws Exception {
        return "["+call(value,"x")+","+call(value,"y")+","+call(value,"z")+"]";
    }

    private static CompletableFuture<String> clientAudio(Class<?> bridge,String nonce,boolean calibration,boolean bounds) throws Exception {
        long renderSampleNanos=System.nanoTime();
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
        var active=new IdentityHashMap<Object,Boolean>();
        sources.values().forEach(instance->active.put(instance,true));
        int channelCount=0;
        for(Object instance:channels.keySet())if(speakerClass.isInstance(instance)){
            active.putIfAbsent(instance,false);
            channelCount++;
        }
        var observed=new ArrayList<AudioSource>();
        Class<?> soundInstance=loader.loadClass("net.minecraft.client.resources.sounds.SoundInstance");
        var isActive=soundManager.getClass().getMethod("isActive",soundInstance);
        String otherSounds="";
        if(bounds&&Boolean.getBoolean("abs.e2e.audioControl")) {
            var location=soundInstance.getMethod("getLocation");
            var category=soundInstance.getMethod("getSource");
            var rows=new ArrayList<String>();
            for(Object instance:channels.keySet()) {
                if(speakerClass.isInstance(instance))continue;
                if(rows.size()==16)break;
                rows.add("{\"id\":"+q(location.invoke(instance))+",\"category\":"+q(category.invoke(instance))
                    +",\"active\":"+isActive.invoke(soundManager,instance)+"}");
            }
            otherSounds=",\"otherSounds\":["+String.join(",",rows)+"],\"omittedOtherSounds\":"
                +(channels.size()-channelCount-rows.size());
        }
        Map<?,?> offsets=(Map<?,?>)field(store,"PLAYBACK_STARTS");
        Map<?,?> resources=(Map<?,?>)field(store,"STORE");
        for(var entry:active.entrySet()){
            if(observed.size()==16)break;
            Object instance=entry.getKey(),resource=call(instance,"getDynamicResourceLoc");
            Object offset=offsets.get(resource),handle=channels.get(instance);
            byte[] bytes=(byte[])resources.get(resource);
            String renderJson="{\"position\":"+position(call(instance,"getSpeakerPos"))
                +",\"playbackId\":"+q(resource)+",\"managed\":"+entry.getValue()
                +",\"soundManagerActive\":"+isActive.invoke(soundManager,instance)
                +",\"channelAssigned\":"+(handle!=null)
                +",\"startOffsetSeconds\":"+(offset==null?"null":field(offset,"offsetSeconds"))
                +",\"dynamicBytes\":"+(bytes==null?"null":bytes.length)
                +",\"gain\":"+call(instance,"getVolume")
                +(bounds?",\"sourceCenter\":"+position(instance):"");
            observed.add(new AudioSource(renderJson,handle));
        }
        boolean loaded=(boolean)field(engine,"loaded");
        Object player=calibration?mc.getClass().getField("player").get(mc):null;
        String listenerObservation=player==null?"":",\"playerPosition\":"+position(player)+",\"playerYaw\":"+call(player,"getYRot");
        String cameraObservation="";
        if(bounds && player!=null) {
            Object camera=call(mc.getClass().getField("gameRenderer").get(mc),"getMainCamera");
            String look=vector(call(camera,"getLookVector")), up=vector(call(camera,"getUpVector"));
            cameraObservation=",\"cameraPosition\":"+vector(call(camera,"getPosition"))
                +",\"cameraYawPitch\":["+call(camera,"getYRot")+","+call(camera,"getXRot")+"]"
                +",\"cameraOrientation\":"+look.substring(0,look.length()-1)+","+up.substring(1);
        }
        String base="{\"nonce\":"+q(nonce)+",\"dimension\":"+(level==null?"null":q(call(call(level,"dimension"),"location")))
            +",\"engineLoaded\":"+loaded+",\"activeSources\":"+sources.size()
            +",\"downloads\":"+((Map<?,?>)field(manager,"downloads")).size()
            +",\"clientTransfers\":"+((Map<?,?>)field(manager,"transfers")).size()
            +",\"dynamicResources\":"+resources.size()
            +",\"channels\":"+channelCount+",\"omittedSources\":"+(active.size()-observed.size())
            +",\"masterVolume\":"+volume.invoke(options,field(soundSource,"MASTER"))
            +",\"blocksVolume\":"+volume.invoke(options,field(soundSource,"BLOCKS"))
            +",\"subtitle\":"+q(call(subtitle,"getSubtitle"))+",\"subtitleTicks\":"+field(subtitle,"ticksRemaining")
            +listenerObservation+cameraObservation+otherSounds;
        if(!loaded){
            String rows=String.join(",",observed.stream().map(s->s.renderJson()+",\"openAlSample\":\"engine-unavailable\",\"openAlState\":null,\"openAlBufferSeconds\":null}").toList());
            return CompletableFuture.completedFuture(base+",\"sources\":["+rows+"],\"audioSampleDelayNanos\":null}");
        }
        CompletableFuture<String> result=new CompletableFuture<>();
        Object channelAccess=field(engine,"channelAccess");
        Object library=field(engine,"library");
        Class<?> al=loader.loadClass("org.lwjgl.openal.AL10");
        var getInteger=al.getMethod("alGetSourcei",int.class,int.class);
        var getFloat=al.getMethod("alGetSourcef",int.class,int.class);
        // Run native queries and pool inspection on Minecraft's audio executor.
        channelAccess.getClass().getMethod("executeOnChannels",Consumer.class).invoke(channelAccess,(Consumer<Object>)ignored->{
            try {
                long audioSampleDelayNanos=System.nanoTime()-renderSampleNanos;
                var rows=new ArrayList<String>();
                for(AudioSource observation:observed){
                    Object handle=observation.handle();
                    Object channel=handle==null?null:field(handle,"channel");
                    Object state=null,seconds=null,gain=null,queued=null,processed=null;
                    String status=handle==null?"unassigned":"released";
                    if(channel!=null){
                        int source=(int)field(channel,"source");
                        state=getInteger.invoke(null,source,0x1010); // AL_SOURCE_STATE
                        seconds=getFloat.invoke(null,source,0x1024); // AL_SEC_OFFSET
                        if(calibration)gain=getFloat.invoke(null,source,0x100A); // AL_GAIN
                        if(bounds) {
                            queued=getInteger.invoke(null,source,0x1015); // AL_BUFFERS_QUEUED
                            processed=getInteger.invoke(null,source,0x1016); // AL_BUFFERS_PROCESSED
                        }
                        status="sampled";
                    }
                    rows.add(observation.renderJson()+",\"openAlState\":"+state+",\"openAlBufferSeconds\":"+seconds
                        +(calibration?",\"openAlGain\":"+gain:"")
                        +(bounds?",\"buffersQueued\":"+queued+",\"buffersProcessed\":"+processed:"")
                        +",\"openAlSample\":"+q(status)+"}");
                }
                Object pool=field(library,"streamingChannels");
                var used=pool.getClass().getMethod("getUsedCount");
                used.setAccessible(true);
                String nativeListener="";
                if(bounds) {
                    var listener=al.getMethod("alGetListenerfv",int.class,float[].class);
                    float[] position=new float[3], orientation=new float[6];
                    listener.invoke(null,0x1004,position); // AL_POSITION
                    listener.invoke(null,0x100F,orientation); // AL_ORIENTATION
                    nativeListener=",\"listenerPosition\":"+Arrays.toString(position)
                        +",\"listenerOrientation\":"+Arrays.toString(orientation)
                        +",\"listenerGain\":"+al.getMethod("alGetListenerf",int.class).invoke(null,0x100A);
                }
                result.complete(base+",\"sources\":["+String.join(",",rows)+"],\"audioSampleDelayNanos\":"+audioSampleDelayNanos
                    +",\"audioDevice\":"+q(call(library,"getCurrentDeviceName"))
                    +",\"streamingChannelsUsed\":"+used.invoke(pool)+nativeListener+"}");
            } catch(Exception error) {result.completeExceptionally(error);}
        });
        return result;
    }

    private static String audioVolume(Class<?> bridge,String nonce,String[] request) throws Exception {
        if(request.length!=4 || !(request[2].equals("MASTER")||request[2].equals("BLOCKS"))
                || !request[3].matches("0|0\\.5|1")) throw new IllegalArgumentException("Unexpected audio option");
        Object mc=bridge.getMethod("mc").invoke(null);
        Object options=mc.getClass().getField("options").get(mc);
        Class<?> soundSource=mc.getClass().getClassLoader().loadClass("net.minecraft.sounds.SoundSource");
        Object option=options.getClass().getMethod("getSoundSourceOptionInstance",soundSource)
            .invoke(options,field(soundSource,request[2]));
        option.getClass().getMethod("set",Object.class).invoke(option,Double.valueOf(request[3]));
        return "{\"nonce\":"+q(nonce)+",\"value\":"+call(option,"get")+"}";
    }

    private static String serverAudio(Class<?> bridge,String nonce,String[] request) throws Exception {
        if(request.length!=6 || !request[2].matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))throw new IllegalArgumentException("Expected audio dimension x y z");
        Object server=bridge.getMethod("server").invoke(null);
        Object level=null;
        for(Object candidate:(Iterable<?>)call(server,"getAllLevels")){
            if(request[2].equals(call(call(candidate,"dimension"),"location").toString())){
                level=candidate;
                break;
            }
        }
        if(level==null)throw new IllegalArgumentException("Unknown dimension");
        ClassLoader loader=server.getClass().getClassLoader();
        Class<?> posType=loader.loadClass("net.minecraft.core.BlockPos");
        Object pos=posType.getConstructor(int.class,int.class,int.class)
            .newInstance(Integer.parseInt(request[3]),Integer.parseInt(request[4]),Integer.parseInt(request[5]));
        boolean loaded=(boolean)level.getClass().getMethod("hasChunkAt",posType).invoke(level,pos);
        Object block=loaded?level.getClass().getMethod("getBlockEntity",posType).invoke(level,pos):null;
        Object speaker=loader.loadClass(ABS+"blockentity.SpeakerBlockEntity").isInstance(block)?block:null;
        Object active=field(loader.loadClass(ABS+"server.AudioTransferService"),"activeTransfers");
        Object tokens=field(loader.loadClass(ABS+"server.TokenStore"),"store");
        int count;
        synchronized(active){count=((Map<?,?>)field(active,"byToken")).size();}
        long tick=(long)call(level,"getGameTime");
        Object session=null;
        boolean playing=speaker!=null && (boolean)call(speaker,"isPlaying");
        boolean legacy=false;
        if(playing){
            try {session=field(speaker,"playback");}
            catch(NoSuchFieldException previousVersion){legacy=true;}
        }
        long end=session!=null?(long)call(session,"endsAtTick"):legacy?(long)field(speaker,"playbackEndsAtTick"):-1L;
        Object start=session!=null?call(session,"startedAtNanos"):legacy?field(speaker,"playbackStartedAtNanos"):-1L;
        Object content=session!=null?call(session,"content"):speaker==null?null:call(speaker,"getAudioFile");
        return "{\"nonce\":"+q(nonce)+",\"dimension\":"+q(request[2])+",\"position\":"+position(pos)
            +",\"chunkLoaded\":"+loaded+",\"speakerPresent\":"+(speaker!=null)+",\"gameTick\":"+tick
            +",\"playing\":"+playing
            +",\"content\":"+(content==null?"null":q(content))
            +",\"startedAtNanos\":"+start
            +",\"remainingTicks\":"+Math.max(0,end-tick)+",\"activeTransfers\":"+count
            +",\"outstandingTokens\":"+((Map<?,?>)tokens).size()+"}";
    }

    private static String localWebSession(Class<?> bridge,String nonce) throws Exception {
        Object mc=bridge.getMethod("mc").invoke(null);
        Class<?> type=mc.getClass().getClassLoader().loadClass(ABS+"client.web.ClientWebServer");
        Object web=field(type,"INSTANCE");
        synchronized(web){
            Object server=field(web,"server"),token=field(web,"localToken");
            if(server==null||token==null)return "{\"nonce\":"+q(nonce)+",\"ready\":false}";
            var address=((com.sun.net.httpserver.HttpServer)server).getAddress();
            if(!address.getAddress().isLoopbackAddress())throw new IllegalStateException("Expected loopback WebUI");
            return "{\"nonce\":"+q(nonce)+",\"ready\":true,\"port\":"+address.getPort()+",\"token\":"+q(token)+"}";
        }
    }

    private static void start(Thread serverThread,boolean client) {
        Thread probe=new Thread(()->{
            String previous="";
            while(serverThread.isAlive()) {
                try {
                    Path request=Path.of("runtime-probe.request");
                    if(Files.exists(request)) {
                        String[] requestParts=Files.readString(request).trim().split("\\s+",7);
                        boolean bounds=client && requestParts.length==2 && requestParts[1].equals("audio-bounds");
                        boolean calibration=bounds || (client && requestParts.length==2 && requestParts[1].equals("audio-calibration"));
                        boolean audio=calibration || (requestParts.length>1 && requestParts[1].equals("audio"));
                        boolean volume=client && Boolean.getBoolean("abs.e2e.audioControl")
                            && requestParts.length==4 && requestParts[1].equals("audio-volume");
                        boolean web=client && requestParts.length==2 && requestParts[1].equals("web-session");
                        boolean library=!client && requestParts.length==2 && requestParts[1].equals("library-fixture");
                        boolean boundary=!client && requestParts.length>1 && requestParts[1].equals("audio-boundary");
                        String nonce=requestParts[0];
                        if(!nonce.equals(previous)) {
                            previous=nonce;String result;
                            try {
                                Class<?> bridge=Class.forName(client?"com.coolerpromc.mctest.rpc.ClientThread":"com.coolerpromc.mctest.dedicated.ServerThread",true,serverThread.getContextClassLoader());
                                Supplier<Object> read=()->{
                                    try {
                                        if(library){
                                            // Same rollout gate as GameTest. Never bypass a resource or block permission.
                                            var type=bridge.getClassLoader().loadClass(ABS+"library.ABSLibrary");
                                            var gate=type.getDeclaredField("published");
                                            gate.setAccessible(true);
                                            gate.setBoolean(null,true);
                                            return "{\"nonce\":"+q(nonce)+",\"fixture\":true}";
                                        }
                                        if(audio)return client?clientAudio(bridge,nonce,calibration,bounds):serverAudio(bridge,nonce,requestParts);
                                        if(volume)return audioVolume(bridge,nonce,requestParts);
                                        if(web)return localWebSession(bridge,nonce);
                                        if(boundary){
                                            if(requestParts.length!=4)throw new IllegalArgumentException("Expected boundary phase and window");
                                            ServerLauncher.markAudioTransferBoundary(requestParts[3],requestParts[2]);
                                            return "{\"nonce\":"+q(nonce)+",\"phase\":"+q(requestParts[2])+",\"window\":"+q(requestParts[3])+"}";
                                        }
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
                            String response=(audio||web||boundary||volume||library) && nonce.matches("[0-9a-f-]{36}")
                                ?"runtime-probe-"+nonce+(web?".private":".json")
                                :web?"runtime-probe.private":"runtime-probe.json";
                            Path temp=Path.of(response+".tmp");Files.writeString(temp,result+"\n");Files.move(temp,Path.of(response),StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                    Thread.sleep(50);
                }catch(Exception error) {error.printStackTrace();return;}
            }
        },"e2e-runtime-probe");
        probe.setDaemon(true);probe.start();
    }
}
