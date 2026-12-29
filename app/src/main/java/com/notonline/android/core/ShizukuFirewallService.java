package com.notonline.android.core;

import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.ResultReceiver;

import com.notonline.android.IShizukuFirewallService;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileDescriptor;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

// 运行在 Shizuku 特权进程中：优先直连 connectivity Binder shellCommand，失败回退并发 shell
public class ShizukuFirewallService extends IShizukuFirewallService.Stub {

    private static final int SHELL_BATCH_SIZE = 8;
    private static final Pattern SAFE_CMD = Pattern.compile(
            "^cmd connectivity (set-chain3-enabled (true|false)|set-package-networking-enabled (true|false) [A-Za-z0-9._]+)$"
    );

    public ShizukuFirewallService() {
    }

    @Override
    public String checkCapability() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "ERR:UNSUPPORTED_API";
        }
        Process proc = null;
        try {
            proc = new ProcessBuilder("/system/bin/cmd", "connectivity", "help")
                    .redirectErrorStream(true)
                    .start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            proc.waitFor(3, TimeUnit.SECONDS);
            return sb.toString().contains("set-chain3-enabled") ? "OK" : "ERR:NO_CHAIN3";
        } catch (Throwable e) {
            return "ERR:" + e.getMessage();
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public String runCommands(String[] commands) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "ERR:UNSUPPORTED_API";
        }
        if (commands == null || commands.length == 0) {
            return "OK";
        }
        for (String cmd : commands) {
            if (cmd == null || !SAFE_CMD.matcher(cmd.trim()).matches()) {
                return "ERR:INVALID_CMD";
            }
        }

        // 快速路径：直接走 connectivity 服务的 Binder shellCommand，免去大量进程 fork
        String fastRes = tryRunViaBinder(commands);
        if (fastRes != null) {
            return fastRes;
        }

        // 回退路径：单个 shell 中按 8 路并发执行
        return runViaBatchedShell(commands);
    }

    private String tryRunViaBinder(String[] commands) {
        ParcelFileDescriptor devNull = null;
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "connectivity");
            if (binder == null) {
                return null;
            }
            Class<?> shellCallbackClass = Class.forName("android.os.ShellCallback");
            Method shellCmd = IBinder.class.getMethod(
                    "shellCommand",
                    FileDescriptor.class,
                    FileDescriptor.class,
                    FileDescriptor.class,
                    String[].class,
                    shellCallbackClass,
                    ResultReceiver.class
            );
            devNull = ParcelFileDescriptor.open(new File("/dev/null"), ParcelFileDescriptor.MODE_READ_WRITE);
            FileDescriptor fd = devNull.getFileDescriptor();

            for (String raw : commands) {
                String trimmed = raw.trim();
                String argText = trimmed.substring("cmd connectivity ".length());
                String[] args = argText.split("\\s+");
                boolean isChainToggle = args.length >= 2 && "set-chain3-enabled".equals(args[0]);
                CountDownLatch latch = new CountDownLatch(1);
                AtomicInteger resultCode = new AtomicInteger(-1);
                ResultReceiver receiver = new ResultReceiver(null) {
                    @Override
                    protected void onReceiveResult(int code, Bundle resultData) {
                        resultCode.set(code);
                        latch.countDown();
                    }
                };
                shellCmd.invoke(binder, fd, fd, fd, args, null, receiver);
                if (isChainToggle) {
                    boolean done = latch.await(1500L, TimeUnit.MILLISECONDS);
                    if (!done || resultCode.get() != 0) {
                        return null;
                    }
                }
            }
            return "OK";
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (devNull != null) {
                try {
                    devNull.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private String runViaBatchedShell(String[] commands) {
        Process proc = null;
        try {
            proc = new ProcessBuilder("/system/bin/sh")
                    .redirectErrorStream(true)
                    .start();
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8))) {
                int bgCount = 0;
                for (String raw : commands) {
                    String cmd = raw.trim();
                    if (cmd.startsWith("cmd connectivity set-chain3-enabled ")) {
                        if (bgCount > 0) {
                            writer.write("wait\n");
                            bgCount = 0;
                        }
                        writer.write(cmd + " || { echo ERR:CHAIN3_FAILED; exit 1; }\n");
                    } else {
                        writer.write(cmd + " >/dev/null 2>&1 &\n");
                        bgCount++;
                        if (bgCount >= SHELL_BATCH_SIZE) {
                            writer.write("wait\n");
                            bgCount = 0;
                        }
                    }
                }
                if (bgCount > 0) {
                    writer.write("wait\n");
                }
                writer.write("echo OK\n");
                writer.write("exit 0\n");
                writer.flush();
            }
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            boolean finished = proc.waitFor(25, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return "ERR:TIMEOUT";
            }
            String text = output.toString().trim();
            if (proc.exitValue() == 0 && text.contains("OK")) {
                return "OK";
            }
            return text.isEmpty() ? "ERR:FAILED" : text;
        } catch (Throwable e) {
            return "ERR:" + e.getMessage();
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
