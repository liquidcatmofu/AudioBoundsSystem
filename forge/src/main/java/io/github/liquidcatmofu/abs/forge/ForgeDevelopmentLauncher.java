package io.github.liquidcatmofu.abs.forge;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Development-run entrypoint that terminates leaked Architectury Transformer worker pools after
 * Minecraft returns. This class is excluded from production jars.
 */
public final class ForgeDevelopmentLauncher {
    private static final String DELEGATE_MAIN = "cpw.mods.bootstraplauncher.BootstrapLauncher";

    private ForgeDevelopmentLauncher() {}

    public static void main(String[] args) {
        int exitCode = 0;
        try {
            Method main = Class.forName(DELEGATE_MAIN).getMethod("main", String[].class);
            main.invoke(null, (Object) args);
            if ("server".equals(System.getProperty("fabric.dli.env"))) {
                awaitDedicatedServer();
            }
        } catch (InvocationTargetException e) {
            exitCode = 1;
            e.getCause().printStackTrace();
        } catch (InterruptedException e) {
            exitCode = 1;
            Thread.currentThread().interrupt();
        } catch (ReflectiveOperationException e) {
            exitCode = 1;
            e.printStackTrace();
        } finally {
            System.exit(exitCode);
        }
    }

    private static void awaitDedicatedServer() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if ("Server thread".equals(thread.getName())) {
                    thread.join();
                    return;
                }
            }
            Thread.sleep(50);
        }
    }
}
