package com.notonline.android.core

// 生成 Root（iptables/ip6tables 双表 + Android 13+ chain3 增量并发）与 Shizuku 命令
object FirewallScriptBuilder {

    const val CHAIN_NAME = "NOTONLINE_OUT"
    private const val PARALLEL_BATCH_SIZE = 8
    private val PACKAGE_REGEX = Regex("^[A-Za-z0-9._]+$")

    fun isValidPackageName(pkg: String): Boolean {
        return pkg.isNotEmpty() && pkg.length <= 200 && PACKAGE_REGEX.matches(pkg)
    }

    private fun appendBatchedCmds(
        sb: StringBuilder,
        cmds: List<String>,
        indent: String,
        batchSize: Int = PARALLEL_BATCH_SIZE
    ) {
        if (cmds.isEmpty()) return
        cmds.forEachIndexed { idx, cmd ->
            sb.append(indent).append(cmd).append(" >/dev/null 2>&1 &\n")
            if ((idx + 1) % batchSize == 0) {
                sb.append(indent).append("wait\n")
            }
        }
        if (cmds.size % batchSize != 0) {
            sb.append(indent).append("wait\n")
        }
    }

    fun buildRootApplyScript(
        blockedUids: Set<Int>,
        selfUid: Int,
        prevChain3Packages: Set<String> = emptySet(),
        nextChain3Packages: Set<String> = emptySet(),
        selfPackage: String = "",
        rootSchedulePlan: RootScheduleBuilder.RootSchedulePlan? = null
    ): String {
        val sortedUids = blockedUids.asSequence()
            .filter { it >= 0 && it != selfUid }
            .distinct()
            .sorted()
            .toList()
        val prevValid = prevChain3Packages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val nextValid = nextChain3Packages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val toUnblock = (prevValid - nextValid).sorted().map { "cmd connectivity set-package-networking-enabled true $it" }
        val toBlockDelta = (nextValid - prevValid).sorted().map { "cmd connectivity set-package-networking-enabled false $it" }
        val allNext = nextValid.sorted().map { "cmd connectivity set-package-networking-enabled false $it" }

        val sb = StringBuilder()
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:\$PATH\n")
        sb.append("UID_LIST=\"${sortedUids.joinToString(" ")}\"\n")
        sb.append("restore_table() {\n")
        sb.append("  RBIN=\"\$1\"\n")
        sb.append("  TBL=\"\$2\"\n")
        sb.append("  ACT=\"\$3\"\n")
        sb.append("  command -v \"\$RBIN\" >/dev/null 2>&1 || return 1\n")
        sb.append("  PAYLOAD=\"\$(\n")
        sb.append("    echo \"*\$TBL\"\n")
        sb.append("    echo \":$CHAIN_NAME - [0:0]\"\n")
        sb.append("    echo \"-F $CHAIN_NAME\"\n")
        sb.append("    for U in \$UID_LIST; do\n")
        sb.append("      echo \"-A $CHAIN_NAME -m owner --uid-owner \$U -j \$ACT\"\n")
        sb.append("    done\n")
        sb.append("    echo \"COMMIT\"\n")
        sb.append("  )\"\n")
        sb.append("  printf '%s\\n' \"\$PAYLOAD\" | \"\$RBIN\" -w 3 --noflush 2>/dev/null || printf '%s\\n' \"\$PAYLOAD\" | \"\$RBIN\" --noflush 2>/dev/null\n")
        sb.append("}\n")
        sb.append("apply_table() {\n")
        sb.append("  BIN=\"\$1\"\n")
        sb.append("  RBIN=\"\$2\"\n")
        sb.append("  TBL=\"\$3\"\n")
        sb.append("  ACT=\"\$4\"\n")
        sb.append("  command -v \"\$BIN\" >/dev/null 2>&1 || { echo 0; return 0; }\n")
        sb.append("  W=\"\"\n")
        sb.append("  if \"\$BIN\" -w -t \"\$TBL\" -L OUTPUT >/dev/null 2>&1; then W=\"-w\"; fi\n")
        sb.append("  if ! restore_table \"\$RBIN\" \"\$TBL\" \"\$ACT\"; then\n")
        sb.append("    if ! restore_table \"\$RBIN\" \"\$TBL\" \"DROP\"; then\n")
        sb.append("      \"\$BIN\" \$W -t \"\$TBL\" -N $CHAIN_NAME 2>/dev/null || true\n")
        sb.append("      \"\$BIN\" \$W -t \"\$TBL\" -F $CHAIN_NAME 2>/dev/null || true\n")
        sb.append("      for U in \$UID_LIST; do\n")
        sb.append("        \"\$BIN\" \$W -t \"\$TBL\" -A $CHAIN_NAME -m owner --uid-owner \$U -j \$ACT 2>/dev/null || ")
        sb.append("\"\$BIN\" \$W -t \"\$TBL\" -A $CHAIN_NAME -m owner --uid-owner \$U -j DROP 2>/dev/null || true\n")
        sb.append("      done\n")
        sb.append("    fi\n")
        sb.append("  fi\n")
        sb.append("  while \"\$BIN\" \$W -t \"\$TBL\" -D OUTPUT -j $CHAIN_NAME 2>/dev/null; do :; done\n")
        sb.append("  \"\$BIN\" \$W -t \"\$TBL\" -I OUTPUT 1 -j $CHAIN_NAME 2>/dev/null || true\n")
        sb.append("  CNT=\$(\"\$BIN\" \$W -t \"\$TBL\" -S $CHAIN_NAME 2>/dev/null | grep -c -- 'uid-owner')\n")
        sb.append("  [ -n \"\$CNT\" ] || CNT=0\n")
        sb.append("  echo \"\$CNT\"\n")
        sb.append("}\n")
        // 不放行 -o lo，避免被禁网应用借本地代理绕过拦截；mangle 表在 nat REDIRECT 之前丢包
        sb.append("V4F=\$(apply_table iptables iptables-restore filter \"REJECT --reject-with icmp-port-unreachable\")\n")
        sb.append("V4M=\$(apply_table iptables iptables-restore mangle DROP)\n")
        sb.append("V6F=\$(apply_table ip6tables ip6tables-restore filter \"REJECT --reject-with icmp6-port-unreachable\")\n")
        sb.append("V6M=\$(apply_table ip6tables ip6tables-restore mangle DROP)\n")

        // 先停止旧守护进程（含 Shizuku 守护）并释放其后台切换期间可能额外禁用的包，再应用最新规则
        appendStopAndReleaseStale(sb, RootScheduleBuilder.SCHED_DIR, nextValid, "ROOT")
        appendStopAndReleaseStale(sb, RootScheduleBuilder.SHIZUKU_SCHED_DIR, nextValid, "SHIZUKU")
        sb.append("rm -rf \"${RootScheduleBuilder.SHIZUKU_SCHED_DIR}\"\n")

        // Android 13+ 联动 eBPF chain3：兼容 "chain:enabled" / "enabled" / "true"；目标为空时关闭 chain3 并释放旧包
        sb.append("C3=CHAIN3:SKIP\n")
        sb.append("if cmd connectivity help 2>/dev/null | grep -q 'set-chain3-enabled'; then\n")
        if (nextValid.isEmpty()) {
            appendBatchedCmds(sb, toUnblock, "  ")
            sb.append("  cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n")
            sb.append("  C3=").append(if (prevValid.isNotEmpty()) "CHAIN3:OK_INC" else "CHAIN3:OK_FULL").append("\n")
        } else {
            sb.append("  CUR=\$(cmd connectivity get-chain3-enabled 2>/dev/null || true)\n")
            if (prevValid.isNotEmpty()) {
                sb.append("  if echo \"\$CUR\" | grep -qiE '(enabled|^true\$)' && ! echo \"\$CUR\" | grep -qiE 'disabled|false'; then\n")
                appendBatchedCmds(sb, toUnblock, "    ")
                appendBatchedCmds(sb, toBlockDelta, "    ")
                sb.append("    C3=CHAIN3:OK_INC\n")
                sb.append("  else\n")
                sb.append("    if cmd connectivity set-chain3-enabled true >/dev/null 2>&1; then\n")
                appendBatchedCmds(sb, toUnblock, "      ")
                appendBatchedCmds(sb, allNext, "      ")
                sb.append("      C3=CHAIN3:OK_FULL\n")
                sb.append("    else\n")
                sb.append("      C3=CHAIN3:ERR\n")
                sb.append("    fi\n")
                sb.append("  fi\n")
            } else {
                sb.append("  if cmd connectivity set-chain3-enabled true >/dev/null 2>&1; then\n")
                appendBatchedCmds(sb, allNext, "    ")
                sb.append("    C3=CHAIN3:OK_FULL\n")
                sb.append("  else\n")
                sb.append("    C3=CHAIN3:ERR\n")
                sb.append("  fi\n")
            }
        }
        sb.append("fi\n")
        if (isValidPackageName(selfPackage)) {
            // 为自身豁免 Doze、精确闹钟与后台运行限制，避免定时任务被系统冻结
            sb.append("dumpsys deviceidle whitelist +$selfPackage >/dev/null 2>&1 &\n")
            sb.append("cmd appops set $selfPackage SCHEDULE_EXACT_ALARM allow >/dev/null 2>&1 &\n")
            sb.append("cmd appops set $selfPackage RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 &\n")
            sb.append("wait\n")
        }
        if (rootSchedulePlan != null) {
            sb.append(RootScheduleBuilder.buildInstallAndLaunchSnippet(rootSchedulePlan, nextValid))
        } else {
            sb.append(RootScheduleBuilder.buildStopDaemonSnippet(keepDir = false))
        }
        sb.append("echo \"DIAG:v4_filter=\$V4F v4_mangle=\$V4M v6_filter=\$V6F v6_mangle=\$V6M \$C3\"\n")
        sb.append("if [ ${sortedUids.size} -gt 0 ] && [ \"\$V4F\" = \"0\" ] && [ \"\$V4M\" = \"0\" ] && [ \"\$C3\" != \"CHAIN3:OK_INC\" ] && [ \"\$C3\" != \"CHAIN3:OK_FULL\" ]; then\n")
        sb.append("  echo ERR:NO_RULE_APPLIED\n")
        sb.append("  exit 1\n")
        sb.append("fi\n")
        sb.append("echo OK:${sortedUids.size}\n")
        return sb.toString()
    }

    fun buildRootClearScript(prevChain3Packages: Set<String> = emptySet()): String {
        val prevValid = prevChain3Packages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val toUnblock = prevValid.sorted().map { "cmd connectivity set-package-networking-enabled true $it" }
        val sb = StringBuilder()
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:\$PATH\n")
        sb.append(RootScheduleBuilder.buildStopDaemonSnippet(keepDir = true))
        sb.append(RootScheduleBuilder.buildStopDirDaemonSnippet(RootScheduleBuilder.SHIZUKU_SCHED_DIR, keepDir = true))
        sb.append("clear_table() {\n")
        sb.append("  BIN=\"\$1\"\n")
        sb.append("  TBL=\"\$2\"\n")
        sb.append("  command -v \"\$BIN\" >/dev/null 2>&1 || return 0\n")
        sb.append("  W=\"\"\n")
        sb.append("  if \"\$BIN\" -w -t \"\$TBL\" -L OUTPUT >/dev/null 2>&1; then W=\"-w\"; fi\n")
        sb.append("  while \"\$BIN\" \$W -t \"\$TBL\" -D OUTPUT -j $CHAIN_NAME 2>/dev/null; do :; done\n")
        sb.append("  \"\$BIN\" \$W -t \"\$TBL\" -F $CHAIN_NAME 2>/dev/null || true\n")
        sb.append("  \"\$BIN\" \$W -t \"\$TBL\" -X $CHAIN_NAME 2>/dev/null || true\n")
        sb.append("}\n")
        sb.append("clear_table iptables filter\n")
        sb.append("clear_table iptables mangle\n")
        sb.append("clear_table ip6tables filter\n")
        sb.append("clear_table ip6tables mangle\n")
        sb.append("if cmd connectivity help 2>/dev/null | grep -q 'set-chain3-enabled'; then\n")
        // 先关闭总开关立即恢复全网，再并发清理单个包状态（含后台守护记录的 cur_chain3.list）
        sb.append("  cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n")
        appendBatchedCmds(sb, toUnblock, "  ")
        appendUnblockDirList(sb, RootScheduleBuilder.SCHED_DIR)
        appendUnblockDirList(sb, RootScheduleBuilder.SHIZUKU_SCHED_DIR)
        sb.append("fi\n")
        sb.append("rm -rf \"${RootScheduleBuilder.SCHED_DIR}\" \"${RootScheduleBuilder.SHIZUKU_SCHED_DIR}\"\n")
        sb.append("echo OK:CLEARED\n")
        return sb.toString()
    }

    private fun appendStopAndReleaseStale(
        sb: StringBuilder,
        dir: String,
        nextValid: Set<String>,
        tag: String
    ) {
        sb.append(RootScheduleBuilder.buildStopDirDaemonSnippet(dir, keepDir = true))
        sb.append("if [ -s \"$dir/cur_chain3.list\" ]; then\n")
        if (nextValid.isEmpty()) {
            sb.append("  _EXTRA_UNB=\"\$(cat \"$dir/cur_chain3.list\" 2>/dev/null || true)\"\n")
        } else {
            sb.append("  _NEXT_TMP=\"$dir/_next_c3.tmp\"\n")
            sb.append("  cat <<'EOF_NEXT_C3_").append(tag).append("' > \"\$_NEXT_TMP\"\n")
            nextValid.sorted().forEach { sb.append(it).append('\n') }
            sb.append("EOF_NEXT_C3_").append(tag).append("\n")
            sb.append("  _EXTRA_UNB=\"\$(grep -Fvx -f \"\$_NEXT_TMP\" \"$dir/cur_chain3.list\" 2>/dev/null || true)\"\n")
            sb.append("  rm -f \"\$_NEXT_TMP\"\n")
        }
        sb.append("  _EC=0\n")
        sb.append("  for _P in \$_EXTRA_UNB; do\n")
        sb.append("    cmd connectivity set-package-networking-enabled true \"\$_P\" >/dev/null 2>&1 &\n")
        sb.append("    _EC=\$((_EC + 1))\n")
        sb.append("    if [ \$((_EC % 8)) -eq 0 ]; then wait; fi\n")
        sb.append("  done\n")
        sb.append("  wait\n")
        sb.append("fi\n")
    }

    private fun appendUnblockDirList(sb: StringBuilder, dir: String) {
        sb.append("  if [ -s \"$dir/cur_chain3.list\" ]; then\n")
        sb.append("    _EC=0\n")
        sb.append("    while read -r _P; do\n")
        sb.append("      [ -n \"\$_P\" ] || continue\n")
        sb.append("      cmd connectivity set-package-networking-enabled true \"\$_P\" >/dev/null 2>&1 &\n")
        sb.append("      _EC=\$((_EC + 1))\n")
        sb.append("      if [ \$((_EC % 8)) -eq 0 ]; then wait; fi\n")
        sb.append("    done < \"$dir/cur_chain3.list\"\n")
        sb.append("    wait\n")
        sb.append("  fi\n")
    }

    fun buildShizukuApplyCommands(prevPackages: Set<String>, nextPackages: Set<String>): List<String> {
        val prevValid = prevPackages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val nextValid = nextPackages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val cmds = ArrayList<String>()
        if (nextValid.isEmpty()) {
            cmds.add("cmd connectivity set-chain3-enabled false")
            for (pkg in prevValid.sorted()) {
                cmds.add("cmd connectivity set-package-networking-enabled true $pkg")
            }
            return cmds
        }
        cmds.add("cmd connectivity set-chain3-enabled true")
        for (pkg in (prevValid - nextValid).sorted()) {
            cmds.add("cmd connectivity set-package-networking-enabled true $pkg")
        }
        for (pkg in (nextValid - prevValid).sorted()) {
            cmds.add("cmd connectivity set-package-networking-enabled false $pkg")
        }
        return cmds
    }

    fun buildShizukuClearCommands(prevPackages: Set<String>): List<String> {
        val prevValid = prevPackages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val cmds = ArrayList<String>()
        cmds.add("cmd connectivity set-chain3-enabled false")
        for (pkg in prevValid.sorted()) {
            cmds.add("cmd connectivity set-package-networking-enabled true $pkg")
        }
        return cmds
    }
}
