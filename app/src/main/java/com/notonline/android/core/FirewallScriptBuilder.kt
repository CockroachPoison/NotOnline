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
        nextChain3Packages: Set<String> = emptySet()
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

        // Android 13+ 联动 eBPF chain3：已开启时只做增量并发更新，未开启时并发全量下发
        sb.append("C3=CHAIN3:SKIP\n")
        sb.append("if cmd connectivity help 2>/dev/null | grep -q 'set-chain3-enabled'; then\n")
        sb.append("  CUR=\$(cmd connectivity get-chain3-enabled 2>/dev/null || true)\n")
        if (prevValid.isNotEmpty()) {
            sb.append("  if echo \"\$CUR\" | grep -q 'enabled'; then\n")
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
        sb.append("fi\n")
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
        // 先关闭总开关立即恢复全网，再并发清理单个包状态
        sb.append("  cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n")
        appendBatchedCmds(sb, toUnblock, "  ")
        sb.append("fi\n")
        sb.append("echo OK:CLEARED\n")
        return sb.toString()
    }

    fun buildShizukuApplyCommands(prevPackages: Set<String>, nextPackages: Set<String>): List<String> {
        val prevValid = prevPackages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val nextValid = nextPackages.filterTo(LinkedHashSet()) { isValidPackageName(it) }
        val cmds = ArrayList<String>()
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
