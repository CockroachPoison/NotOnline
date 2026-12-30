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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

// 运行在 Shizuku 特权进程中：优先直连 connectivity Binder shellCommand，失败回退并发 shell；定时守护仅允许 chain3 与白名单校验参数
public class ShizukuFirewallService extends IShizukuFirewallService.Stub {

    private static final int SHELL_BATCH_SIZE = 8;
    private static final int MINUTES_PER_WEEK = 7 * 1440;
    private static final int MAX_STATES = 64;
    private static final String SHIZUKU_SCHED_DIR = "/data/local/tmp/notonline_shizuku_sched";
    private static final Pattern SAFE_CMD = Pattern.compile(
            "^cmd connectivity (set-chain3-enabled (true|false)|set-package-networking-enabled (true|false) [A-Za-z0-9._]+)$"
    );
    private static final Pattern PKG_PATTERN = Pattern.compile("^[A-Za-z0-9._]{1,200}$");
    private static final Pattern TAB_LINE_PATTERN = Pattern.compile("^\\d{1,5} \\d{1,4}$");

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
    public String syncScheduleDaemon(String scheduleTab, int initialStateId, String[] currentPackages, String[] statePackagesCsv) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "ERR:UNSUPPORTED_API";
        }
        if (statePackagesCsv == null || statePackagesCsv.length < 2 || statePackagesCsv.length > MAX_STATES) {
            return "ERR:INVALID_SCHEDULE";
        }
        int stateCount = statePackagesCsv.length;
        if (initialStateId < 0 || initialStateId >= stateCount) {
            return "ERR:INVALID_SCHEDULE";
        }
        if (scheduleTab == null || scheduleTab.trim().isEmpty()) {
            return "ERR:INVALID_SCHEDULE";
        }

        List<String> validTabLines = new ArrayList<>();
        for (String rawLine : scheduleTab.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (!TAB_LINE_PATTERN.matcher(line).matches()) {
                return "ERR:INVALID_SCHEDULE";
            }
            String[] parts = line.split(" ");
            try {
                int wmin = Integer.parseInt(parts[0]);
                int stateId = Integer.parseInt(parts[1]);
                if (wmin < 0 || wmin >= MINUTES_PER_WEEK || stateId < 0 || stateId >= stateCount) {
                    return "ERR:INVALID_SCHEDULE";
                }
                validTabLines.add(wmin + " " + stateId);
            } catch (NumberFormatException e) {
                return "ERR:INVALID_SCHEDULE";
            }
        }
        if (validTabLines.isEmpty()) {
            return "ERR:INVALID_SCHEDULE";
        }

        List<String> curPkgs = validateAndSortPackages(currentPackages);
        if (curPkgs == null) {
            return "ERR:INVALID_PKG";
        }

        List<List<String>> statePkgLists = new ArrayList<>(stateCount);
        for (String csv : statePackagesCsv) {
            if (csv == null || csv.trim().isEmpty()) {
                statePkgLists.add(Collections.emptyList());
                continue;
            }
            String[] tokens = csv.split(",");
            List<String> parsed = validateAndSortPackages(tokens);
            if (parsed == null) {
                return "ERR:INVALID_PKG";
            }
            statePkgLists.add(parsed);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:$PATH\n");
        sb.append("DIR=\"").append(SHIZUKU_SCHED_DIR).append("\"\n");
        appendStopPidSnippet(sb);

        // 释放旧守护后台切换期间可能残留的包
        sb.append("if [ -s \"$DIR/cur_chain3.list\" ]; then\n");
        if (curPkgs.isEmpty()) {
            sb.append("  _EXTRA_UNB=\"$(cat \"$DIR/cur_chain3.list\" 2>/dev/null || true)\"\n");
        } else {
            sb.append("  _NEXT_TMP=\"$DIR/_next_c3.tmp\"\n");
            sb.append("  cat <<'EOF_NEXT_C3' > \"$_NEXT_TMP\"\n");
            for (String p : curPkgs) {
                sb.append(p).append('\n');
            }
            sb.append("EOF_NEXT_C3\n");
            sb.append("  _EXTRA_UNB=\"$(grep -Fvx -f \"$_NEXT_TMP\" \"$DIR/cur_chain3.list\" 2>/dev/null || true)\"\n");
            sb.append("  rm -f \"$_NEXT_TMP\"\n");
        }
        sb.append("  _EC=0\n");
        sb.append("  for _P in $_EXTRA_UNB; do\n");
        sb.append("    cmd connectivity set-package-networking-enabled true \"$_P\" >/dev/null 2>&1 &\n");
        sb.append("    _EC=$((_EC + 1))\n");
        sb.append("    if [ $((_EC % 8)) -eq 0 ]; then wait; fi\n");
        sb.append("  done\n");
        sb.append("  wait\n");
        sb.append("fi\n");

        sb.append("mkdir -p \"$DIR\"\n");
        sb.append("chmod 700 \"$DIR\"\n");
        sb.append("rm -f \"$DIR\"/state_*.sh \"$DIR\"/state_*_c3.list \"$DIR/schedule.tab\" \"$DIR/daemon.sh\" \"$DIR/apply_common.sh\" \"$DIR\"/_*.tmp\n");

        appendFileListSnippet(sb, "$DIR/cur_chain3.list", "EOF_CUR_C3", curPkgs);
        sb.append("printf '%s\\n' \"").append(initialStateId).append("\" > \"$DIR/cur_state.txt\"\n");

        sb.append("cat <<'EOF_SCHED_TAB' > \"$DIR/schedule.tab\"\n");
        for (String line : validTabLines) {
            sb.append(line).append('\n');
        }
        sb.append("EOF_SCHED_TAB\n");

        sb.append("cat <<'EOF_COMMON' > \"$DIR/apply_common.sh\"\n");
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:$PATH\n");
        sb.append("DIR=\"").append(SHIZUKU_SCHED_DIR).append("\"\n");
        sb.append("batch_c3_cmd() {\n");
        sb.append("  ACTION=\"$1\"\n");
        sb.append("  LIST_FILE=\"$2\"\n");
        sb.append("  [ -s \"$LIST_FILE\" ] || return 0\n");
        sb.append("  CNT=0\n");
        sb.append("  while read -r PKG; do\n");
        sb.append("    [ -n \"$PKG\" ] || continue\n");
        sb.append("    cmd connectivity set-package-networking-enabled \"$ACTION\" \"$PKG\" >/dev/null 2>&1 &\n");
        sb.append("    CNT=$((CNT + 1))\n");
        sb.append("    if [ $((CNT % 8)) -eq 0 ]; then wait; fi\n");
        sb.append("  done < \"$LIST_FILE\"\n");
        sb.append("  wait\n");
        sb.append("}\n");
        sb.append("sync_chain3() {\n");
        sb.append("  NEXT_LIST=\"$1\"\n");
        sb.append("  CUR_LIST=\"$DIR/cur_chain3.list\"\n");
        sb.append("  cmd connectivity help 2>/dev/null | grep -q 'set-chain3-enabled' || return 0\n");
        sb.append("  if [ ! -s \"$NEXT_LIST\" ]; then\n");
        sb.append("    batch_c3_cmd true \"$CUR_LIST\"\n");
        sb.append("    cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n");
        sb.append("    : > \"$CUR_LIST\"\n");
        sb.append("    return 0\n");
        sb.append("  fi\n");
        sb.append("  UNBLOCK_TMP=\"$DIR/_unb.tmp\"\n");
        sb.append("  BLOCK_TMP=\"$DIR/_blk.tmp\"\n");
        sb.append("  if [ -s \"$CUR_LIST\" ]; then\n");
        sb.append("    grep -Fvx -f \"$NEXT_LIST\" \"$CUR_LIST\" > \"$UNBLOCK_TMP\" 2>/dev/null || true\n");
        sb.append("    grep -Fvx -f \"$CUR_LIST\" \"$NEXT_LIST\" > \"$BLOCK_TMP\" 2>/dev/null || true\n");
        sb.append("  else\n");
        sb.append("    : > \"$UNBLOCK_TMP\"\n");
        sb.append("    cp \"$NEXT_LIST\" \"$BLOCK_TMP\" 2>/dev/null || : > \"$BLOCK_TMP\"\n");
        sb.append("  fi\n");
        sb.append("  CUR=\"$(cmd connectivity get-chain3-enabled 2>/dev/null || true)\"\n");
        sb.append("  if echo \"$CUR\" | grep -qiE '(enabled|^true$)' && ! echo \"$CUR\" | grep -qiE 'disabled|false'; then\n");
        sb.append("    batch_c3_cmd true \"$UNBLOCK_TMP\"\n");
        sb.append("    batch_c3_cmd false \"$BLOCK_TMP\"\n");
        sb.append("  else\n");
        sb.append("    if cmd connectivity set-chain3-enabled true >/dev/null 2>&1; then\n");
        sb.append("      batch_c3_cmd true \"$UNBLOCK_TMP\"\n");
        sb.append("      batch_c3_cmd false \"$NEXT_LIST\"\n");
        sb.append("    fi\n");
        sb.append("  fi\n");
        sb.append("  cp \"$NEXT_LIST\" \"$CUR_LIST\" 2>/dev/null || : > \"$CUR_LIST\"\n");
        sb.append("  rm -f \"$UNBLOCK_TMP\" \"$BLOCK_TMP\"\n");
        sb.append("}\n");
        sb.append("EOF_COMMON\n");

        for (int i = 0; i < stateCount; i++) {
            String listPath = SHIZUKU_SCHED_DIR + "/state_" + i + "_c3.list";
            appendFileListSnippet(sb, listPath, "EOF_C3_" + i, statePkgLists.get(i));
            sb.append("cat <<'EOF_ST_").append(i).append("' > \"$DIR/state_").append(i).append(".sh\"\n");
            sb.append(buildStateScriptContent(i));
            sb.append("EOF_ST_").append(i).append('\n');
        }

        sb.append("cat <<'EOF_DAEMON' > \"$DIR/daemon.sh\"\n");
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:$PATH\n");
        sb.append("export DIR=\"").append(SHIZUKU_SCHED_DIR).append("\"\n");
        // 若 Shizuku 运行在 root 下，同样迁出应用 cgroup 与 freezer
        sb.append("for CG in /sys/fs/cgroup/cgroup.procs /dev/freezer/cgroup.procs /dev/cpuset/cgroup.procs /dev/cpuctl/cgroup.procs /dev/memcg/cgroup.procs /dev/blkio/cgroup.procs; do\n");
        sb.append("  [ -w \"$CG\" ] && echo \"$$\" > \"$CG\" 2>/dev/null || true\n");
        sb.append("done\n");
        sb.append("echo \"$$\" > \"$DIR/daemon.pid\"\n");
        sb.append("LAST_STATE=\"$(cat \"$DIR/cur_state.txt\" 2>/dev/null || true)\"\n");
        sb.append("while [ -f \"$DIR/daemon.pid\" ] && [ \"$(cat \"$DIR/daemon.pid\" 2>/dev/null)\" = \"$$\" ]; do\n");
        sb.append("  NOW_INFO=\"$(date '+%u %H %M %S' 2>/dev/null || true)\"\n");
        sb.append("  if [ -z \"$NOW_INFO\" ]; then sleep 5; continue; fi\n");
        sb.append("  set -- $NOW_INFO\n");
        sb.append("  DOW=\"${1#0}\"; [ -z \"$DOW\" ] && DOW=1\n");
        sb.append("  HH=\"${2#0}\"; [ -z \"$HH\" ] && HH=0\n");
        sb.append("  MM=\"${3#0}\"; [ -z \"$MM\" ] && MM=0\n");
        sb.append("  SS=\"${4#0}\"; [ -z \"$SS\" ] && SS=0\n");
        sb.append("  WMIN=$(( (DOW - 1) * 1440 + HH * 60 + MM ))\n");
        sb.append("  FIRST_W=\"\"\n");
        sb.append("  LAST_S=\"\"\n");
        sb.append("  DESIRED=\"\"\n");
        sb.append("  NEXT_W=\"\"\n");
        sb.append("  while read -r EW ES; do\n");
        sb.append("    [ -n \"$EW\" ] && [ -n \"$ES\" ] || continue\n");
        sb.append("    if [ -z \"$FIRST_W\" ]; then FIRST_W=\"$EW\"; fi\n");
        sb.append("    LAST_S=\"$ES\"\n");
        sb.append("    if [ \"$EW\" -le \"$WMIN\" ]; then\n");
        sb.append("      DESIRED=\"$ES\"\n");
        sb.append("    elif [ -z \"$NEXT_W\" ]; then\n");
        sb.append("      NEXT_W=\"$EW\"\n");
        sb.append("    fi\n");
        sb.append("  done < \"$DIR/schedule.tab\"\n");
        sb.append("  if [ -z \"$DESIRED\" ]; then DESIRED=\"$LAST_S\"; fi\n");
        sb.append("  if [ -n \"$DESIRED\" ] && [ \"$DESIRED\" != \"$LAST_STATE\" ] && [ -f \"$DIR/state_${DESIRED}.sh\" ]; then\n");
        sb.append("    if sh \"$DIR/state_${DESIRED}.sh\" >\"$DIR/last_err.log\" 2>&1; then\n");
        sb.append("      rm -f \"$DIR/last_err.log\"\n");
        sb.append("      LAST_STATE=\"$DESIRED\"\n");
        sb.append("      printf '%s\\n' \"$LAST_STATE\" > \"$DIR/cur_state.txt\"\n");
        sb.append("      log -t NotOnline \"shizuku_sched switched state=$LAST_STATE wmin=$WMIN\" >/dev/null 2>&1 || true\n");
        sb.append("    else\n");
        sb.append("      log -t NotOnline \"shizuku_sched FAILED state=$DESIRED wmin=$WMIN\" >/dev/null 2>&1 || true\n");
        sb.append("    fi\n");
        sb.append("  fi\n");
        sb.append("  if [ -n \"$NEXT_W\" ]; then\n");
        sb.append("    DIFF_MIN=$(( NEXT_W - WMIN ))\n");
        sb.append("  elif [ -n \"$FIRST_W\" ]; then\n");
        sb.append("    DIFF_MIN=$(( 10080 - WMIN + FIRST_W ))\n");
        sb.append("  else\n");
        sb.append("    DIFF_MIN=1\n");
        sb.append("  fi\n");
        sb.append("  if [ \"$DIFF_MIN\" -le 0 ]; then DIFF_MIN=1; fi\n");
        sb.append("  WAIT_SEC=$(( DIFF_MIN * 60 - SS ))\n");
        sb.append("  if [ \"$WAIT_SEC\" -lt 1 ]; then WAIT_SEC=1; fi\n");
        sb.append("  if [ \"$WAIT_SEC\" -gt 10 ]; then WAIT_SEC=10; fi\n");
        sb.append("  sleep \"$WAIT_SEC\"\n");
        sb.append("done\n");
        sb.append("EOF_DAEMON\n");

        sb.append("chmod 700 \"$DIR/daemon.sh\" \"$DIR/apply_common.sh\" \"$DIR\"/state_*.sh 2>/dev/null || true\n");
        sb.append("if command -v setsid >/dev/null 2>&1; then\n");
        sb.append("  setsid sh \"$DIR/daemon.sh\" </dev/null >/dev/null 2>&1 &\n");
        sb.append("else\n");
        sb.append("  nohup sh \"$DIR/daemon.sh\" </dev/null >/dev/null 2>&1 &\n");
        sb.append("fi\n");
        sb.append("echo OK\n");
        sb.append("exit 0\n");

        return runShellScript(sb.toString(), 20L);
    }

    @Override
    public String stopScheduleDaemon(String[] keepBlockedPackages) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "ERR:UNSUPPORTED_API";
        }
        List<String> keepPkgs = validateAndSortPackages(keepBlockedPackages);
        if (keepPkgs == null) {
            return "ERR:INVALID_PKG";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:$PATH\n");
        sb.append("DIR=\"").append(SHIZUKU_SCHED_DIR).append("\"\n");
        appendStopPidSnippet(sb);
        sb.append("if [ -s \"$DIR/cur_chain3.list\" ]; then\n");
        if (keepPkgs.isEmpty()) {
            sb.append("  _EC=0\n");
            sb.append("  while read -r _P; do\n");
            sb.append("    [ -n \"$_P\" ] || continue\n");
            sb.append("    cmd connectivity set-package-networking-enabled true \"$_P\" >/dev/null 2>&1 &\n");
            sb.append("    _EC=$((_EC + 1))\n");
            sb.append("    if [ $((_EC % 8)) -eq 0 ]; then wait; fi\n");
            sb.append("  done < \"$DIR/cur_chain3.list\"\n");
            sb.append("  wait\n");
            sb.append("  cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n");
        } else {
            sb.append("  _KEEP_TMP=\"$DIR/_keep.tmp\"\n");
            appendFileListSnippet(sb, "$_KEEP_TMP", "EOF_KEEP", keepPkgs);
            sb.append("  _UNB=\"$(grep -Fvx -f \"$_KEEP_TMP\" \"$DIR/cur_chain3.list\" 2>/dev/null || true)\"\n");
            sb.append("  rm -f \"$_KEEP_TMP\"\n");
            sb.append("  _EC=0\n");
            sb.append("  for _P in $_UNB; do\n");
            sb.append("    cmd connectivity set-package-networking-enabled true \"$_P\" >/dev/null 2>&1 &\n");
            sb.append("    _EC=$((_EC + 1))\n");
            sb.append("    if [ $((_EC % 8)) -eq 0 ]; then wait; fi\n");
            sb.append("  done\n");
            sb.append("  wait\n");
        }
        sb.append("fi\n");
        sb.append("rm -rf \"$DIR\"\n");
        sb.append("echo OK\n");
        sb.append("exit 0\n");

        return runShellScript(sb.toString(), 15L);
    }

    public static String buildStateScriptContent(int stateId) {
        return ". \"" + SHIZUKU_SCHED_DIR + "/apply_common.sh\"\n"
                + "sync_chain3 \"" + SHIZUKU_SCHED_DIR + "/state_" + stateId + "_c3.list\"\n";
    }

    private List<String> validateAndSortPackages(String[] raw) {
        Set<String> set = new LinkedHashSet<>();
        if (raw == null) {
            return Collections.emptyList();
        }
        for (String item : raw) {
            if (item == null) continue;
            String trimmed = item.trim();
            if (trimmed.isEmpty()) continue;
            if (!PKG_PATTERN.matcher(trimmed).matches()) {
                return null;
            }
            set.add(trimmed);
        }
        List<String> sorted = new ArrayList<>(set);
        Collections.sort(sorted);
        return sorted;
    }

    private void appendStopPidSnippet(StringBuilder sb) {
        sb.append("if [ -f \"$DIR/daemon.pid\" ]; then\n");
        sb.append("  _OLD_PID=\"$(cat \"$DIR/daemon.pid\" 2>/dev/null || true)\"\n");
        sb.append("  rm -f \"$DIR/daemon.pid\"\n");
        sb.append("  if [ -n \"$_OLD_PID\" ]; then\n");
        sb.append("    kill \"$_OLD_PID\" 2>/dev/null || true\n");
        sb.append("  fi\n");
        sb.append("fi\n");
    }

    private void appendFileListSnippet(StringBuilder sb, String targetPath, String marker, List<String> items) {
        if (items.isEmpty()) {
            sb.append(": > \"").append(targetPath).append("\"\n");
            return;
        }
        sb.append("cat <<'").append(marker).append("' > \"").append(targetPath).append("\"\n");
        for (String item : items) {
            sb.append(item).append('\n');
        }
        sb.append(marker).append('\n');
    }

    private String runShellScript(String script, long timeoutSeconds) {
        Process proc = null;
        try {
            proc = new ProcessBuilder("/system/bin/sh")
                    .redirectErrorStream(true)
                    .start();
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8))) {
                writer.write(script);
                writer.flush();
            }
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            boolean finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS);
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
