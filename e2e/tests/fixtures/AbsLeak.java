package io.github.liquidcatmofu.abs.fixture;
public final class AbsLeak {
    public static void libraryWorker() {dev.architectury.transformer.handler.TinyRemapperPreparedTransformerHandler.prepare();}
    public static void start() {Thread worker=new Thread(()->{try{Thread.sleep(60_000);}catch(InterruptedException ignored){}},"generic-worker");worker.setDaemon(true);worker.start();}
}
