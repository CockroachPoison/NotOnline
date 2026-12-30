package com.notonline.android.core

import com.notonline.android.model.AppSettings
import com.notonline.android.model.UidGroup
import java.util.Calendar
import java.util.TimeZone

// 预编译每周定时切换计划并生成脱离应用 cgroup 的 uid=0 守护脚本，避免 ColorOS o-stop 等强停杀掉 AlarmManager
object RootScheduleBuilder {

    const val SCHED_DIR = "/data/local/tmp/notonline_sched"
    const val SHIZUKU_SCHED_DIR = "/data/local/tmp/notonline_shizuku_sched"
    private const val MINUTES_PER_WEEK = 7 * 1440

    data class RootScheduleState(
        val id: Int,
        val blockedUids: List<Int>,
        val chain3Packages: List<String>
    )

    data class RootScheduleEntry(
        val weekMinute: Int,
        val stateId: Int
    )

    data class RootSchedulePlan(
        val states: List<RootScheduleState>,
        val entries: List<RootScheduleEntry>,
        val initialStateId: Int
    )

    data class ShizukuSchedulePlan(
        val states: List<List<String>>,
        val entries: List<RootScheduleEntry>,
        val initialStateId: Int
    ) {
        fun formatScheduleTab(): String = entries.joinToString("\n") { "${it.weekMinute} ${it.stateId}" }
        fun formatStatePackagesCsv(): Array<String> = states.map { it.joinToString(",") }.toTypedArray()
    }

    fun resolveStateForWeekMinute(entries: List<RootScheduleEntry>, weekMinute: Int): Int {
        require(entries.isNotEmpty()) { "Schedule entries must not be empty" }
        var matched: Int? = null
        for (entry in entries) {
            if (entry.weekMinute <= weekMinute) {
                matched = entry.stateId
            } else {
                break
            }
        }
        return matched ?: entries.last().stateId
    }

    fun buildWeeklySchedulePlan(
        groups: List<UidGroup>,
        settings: AppSettings,
        selfUid: Int,
        nowMillis: Long = System.currentTimeMillis(),
        tz: TimeZone = TimeZone.getDefault()
    ): RootSchedulePlan? {
        val validRules = settings.schedules.filter { it.enabled && ScheduleEngine.isRuleValid(it) }
        if (validRules.isEmpty()) return null

        val boundarySet = sortedSetOf<Int>()
        for (rule in validRules) {
            for (dayIdx in 0..6) {
                if (ScheduleEngine.hasDay(rule.daysOfWeek, dayIdx)) {
                    boundarySet.add(dayIdx * 1440 + rule.startMinute)
                }
                val hasEndOnDay = if (rule.startMinute < rule.endMinute) {
                    ScheduleEngine.hasDay(rule.daysOfWeek, dayIdx)
                } else {
                    ScheduleEngine.hasDay(rule.daysOfWeek, (dayIdx + 6) % 7)
                }
                if (hasEndOnDay) {
                    boundarySet.add(dayIdx * 1440 + rule.endMinute)
                }
            }
        }
        if (boundarySet.isEmpty()) return null

        val nowCal = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
        val curDayIdx = ScheduleEngine.dayIndexFromCalendar(nowCal.get(Calendar.DAY_OF_WEEK))
        val currentWmin = curDayIdx * 1440 + nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)

        val weekStartCal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -curDayIdx)
        }
        val evalCal = Calendar.getInstance(tz)

        val stateKeyToId = LinkedHashMap<Pair<List<Int>, List<String>>, Int>()
        val states = ArrayList<RootScheduleState>()
        val entries = ArrayList<RootScheduleEntry>(boundarySet.size)

        for (wmin in boundarySet) {
            if (wmin !in 0 until MINUTES_PER_WEEK) continue
            evalCal.timeInMillis = weekStartCal.timeInMillis
            evalCal.add(Calendar.DAY_OF_YEAR, wmin / 1440)
            evalCal.set(Calendar.HOUR_OF_DAY, (wmin % 1440) / 60)
            evalCal.set(Calendar.MINUTE, wmin % 60)
            evalCal.set(Calendar.SECOND, 1)
            evalCal.set(Calendar.MILLISECOND, 0)
            val evalMs = evalCal.timeInMillis

            val uids = FirewallPolicy.collectBlockedUids(groups, settings, evalMs)
                .asSequence()
                .filter { it >= 0 && it != selfUid }
                .distinct()
                .sorted()
                .toList()
            val c3Pkgs = FirewallPolicy.collectShizukuRepresentativePackages(groups, settings, evalMs)
                .asSequence()
                .filter { FirewallScriptBuilder.isValidPackageName(it) }
                .distinct()
                .sorted()
                .toList()

            val sig = uids to c3Pkgs
            val stateId = stateKeyToId.getOrPut(sig) {
                val id = states.size
                states.add(RootScheduleState(id = id, blockedUids = uids, chain3Packages = c3Pkgs))
                id
            }
            entries.add(RootScheduleEntry(weekMinute = wmin, stateId = stateId))
        }

        if (states.size <= 1 || entries.isEmpty()) return null
        val initialStateId = resolveStateForWeekMinute(entries, currentWmin)
        return RootSchedulePlan(
            states = states,
            entries = entries,
            initialStateId = initialStateId
        )
    }

    fun buildShizukuSchedulePlan(
        groups: List<UidGroup>,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis(),
        tz: TimeZone = TimeZone.getDefault()
    ): ShizukuSchedulePlan? {
        val validRules = settings.schedules.filter { it.enabled && ScheduleEngine.isRuleValid(it) }
        if (validRules.isEmpty()) return null

        val boundarySet = sortedSetOf<Int>()
        for (rule in validRules) {
            for (dayIdx in 0..6) {
                if (ScheduleEngine.hasDay(rule.daysOfWeek, dayIdx)) {
                    boundarySet.add(dayIdx * 1440 + rule.startMinute)
                }
                val hasEndOnDay = if (rule.startMinute < rule.endMinute) {
                    ScheduleEngine.hasDay(rule.daysOfWeek, dayIdx)
                } else {
                    ScheduleEngine.hasDay(rule.daysOfWeek, (dayIdx + 6) % 7)
                }
                if (hasEndOnDay) {
                    boundarySet.add(dayIdx * 1440 + rule.endMinute)
                }
            }
        }
        if (boundarySet.isEmpty()) return null

        val nowCal = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
        val curDayIdx = ScheduleEngine.dayIndexFromCalendar(nowCal.get(Calendar.DAY_OF_WEEK))
        val currentWmin = curDayIdx * 1440 + nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)

        val weekStartCal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -curDayIdx)
        }
        val evalCal = Calendar.getInstance(tz)

        val stateKeyToId = LinkedHashMap<List<String>, Int>()
        val states = ArrayList<List<String>>()
        val entries = ArrayList<RootScheduleEntry>(boundarySet.size)

        for (wmin in boundarySet) {
            if (wmin !in 0 until MINUTES_PER_WEEK) continue
            evalCal.timeInMillis = weekStartCal.timeInMillis
            evalCal.add(Calendar.DAY_OF_YEAR, wmin / 1440)
            evalCal.set(Calendar.HOUR_OF_DAY, (wmin % 1440) / 60)
            evalCal.set(Calendar.MINUTE, wmin % 60)
            evalCal.set(Calendar.SECOND, 1)
            evalCal.set(Calendar.MILLISECOND, 0)
            val evalMs = evalCal.timeInMillis

            val c3Pkgs = FirewallPolicy.collectShizukuRepresentativePackages(groups, settings, evalMs)
                .asSequence()
                .filter { FirewallScriptBuilder.isValidPackageName(it) }
                .distinct()
                .sorted()
                .toList()

            val stateId = stateKeyToId.getOrPut(c3Pkgs) {
                val id = states.size
                states.add(c3Pkgs)
                id
            }
            entries.add(RootScheduleEntry(weekMinute = wmin, stateId = stateId))
        }

        if (states.size <= 1 || entries.isEmpty()) return null
        val initialStateId = resolveStateForWeekMinute(entries, currentWmin)
        return ShizukuSchedulePlan(
            states = states,
            entries = entries,
            initialStateId = initialStateId
        )
    }

    fun buildStopDirDaemonSnippet(dir: String, keepDir: Boolean = false): String {
        val sb = StringBuilder()
        sb.append("if [ -f \"$dir/daemon.pid\" ]; then\n")
        sb.append("  _OLD_PID=\"\$(cat \"$dir/daemon.pid\" 2>/dev/null || true)\"\n")
        sb.append("  rm -f \"$dir/daemon.pid\"\n")
        sb.append("  if [ -n \"\$_OLD_PID\" ]; then\n")
        sb.append("    kill \"\$_OLD_PID\" 2>/dev/null || true\n")
        sb.append("  fi\n")
        sb.append("fi\n")
        if (!keepDir) {
            sb.append("rm -rf \"$dir\"\n")
        }
        return sb.toString()
    }

    fun buildStopDaemonSnippet(keepDir: Boolean = false): String {
        return buildStopDirDaemonSnippet(SCHED_DIR, keepDir)
    }

    fun buildInstallAndLaunchSnippet(
        plan: RootSchedulePlan,
        currentChain3Packages: Set<String>
    ): String {
        val curValid = currentChain3Packages
            .asSequence()
            .filter { FirewallScriptBuilder.isValidPackageName(it) }
            .distinct()
            .sorted()
            .toList()
        val chainName = FirewallScriptBuilder.CHAIN_NAME
        val sb = StringBuilder()

        sb.append(buildStopDaemonSnippet(keepDir = true))
        sb.append("mkdir -p \"$SCHED_DIR\"\n")
        sb.append("chmod 700 \"$SCHED_DIR\"\n")
        sb.append("rm -f \"$SCHED_DIR\"/state_*.sh \"$SCHED_DIR\"/state_*_c3.list \"$SCHED_DIR/schedule.tab\" \"$SCHED_DIR/daemon.sh\" \"$SCHED_DIR/apply_common.sh\" \"$SCHED_DIR\"/_*.tmp\n")

        // 写入当前已生效的 chain3 包名列表
        if (curValid.isEmpty()) {
            sb.append(": > \"$SCHED_DIR/cur_chain3.list\"\n")
        } else {
            sb.append("cat <<'EOF_CUR_C3' > \"$SCHED_DIR/cur_chain3.list\"\n")
            curValid.forEach { sb.append(it).append('\n') }
            sb.append("EOF_CUR_C3\n")
        }

        sb.append("printf '%s\\n' \"${plan.initialStateId}\" > \"$SCHED_DIR/cur_state.txt\"\n")

        sb.append("cat <<'EOF_SCHED_TAB' > \"$SCHED_DIR/schedule.tab\"\n")
        plan.entries.forEach { entry ->
            sb.append(entry.weekMinute).append(' ').append(entry.stateId).append('\n')
        }
        sb.append("EOF_SCHED_TAB\n")

        sb.append("cat <<'EOF_COMMON' > \"$SCHED_DIR/apply_common.sh\"\n")
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:\$PATH\n")
        sb.append("DIR=\"$SCHED_DIR\"\n")
        sb.append("restore_table() {\n")
        sb.append("  RBIN=\"\$1\"\n")
        sb.append("  TBL=\"\$2\"\n")
        sb.append("  ACT=\"\$3\"\n")
        sb.append("  UIDS=\"\$4\"\n")
        sb.append("  command -v \"\$RBIN\" >/dev/null 2>&1 || return 1\n")
        sb.append("  PAYLOAD=\"\$(\n")
        sb.append("    echo \"*\$TBL\"\n")
        sb.append("    echo \":$chainName - [0:0]\"\n")
        sb.append("    echo \"-F $chainName\"\n")
        sb.append("    for U in \$UIDS; do\n")
        sb.append("      echo \"-A $chainName -m owner --uid-owner \$U -j \$ACT\"\n")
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
        sb.append("  UIDS=\"\$5\"\n")
        sb.append("  command -v \"\$BIN\" >/dev/null 2>&1 || return 0\n")
        sb.append("  W=\"\"\n")
        sb.append("  if \"\$BIN\" -w -t \"\$TBL\" -L OUTPUT >/dev/null 2>&1; then W=\"-w\"; fi\n")
        sb.append("  if ! restore_table \"\$RBIN\" \"\$TBL\" \"\$ACT\" \"\$UIDS\"; then\n")
        sb.append("    if ! restore_table \"\$RBIN\" \"\$TBL\" \"DROP\" \"\$UIDS\"; then\n")
        sb.append("      \"\$BIN\" \$W -t \"\$TBL\" -N $chainName 2>/dev/null || true\n")
        sb.append("      \"\$BIN\" \$W -t \"\$TBL\" -F $chainName 2>/dev/null || true\n")
        sb.append("      for U in \$UIDS; do\n")
        sb.append("        \"\$BIN\" \$W -t \"\$TBL\" -A $chainName -m owner --uid-owner \$U -j \$ACT 2>/dev/null || \"\$BIN\" \$W -t \"\$TBL\" -A $chainName -m owner --uid-owner \$U -j DROP 2>/dev/null || true\n")
        sb.append("      done\n")
        sb.append("    fi\n")
        sb.append("  fi\n")
        sb.append("  while \"\$BIN\" \$W -t \"\$TBL\" -D OUTPUT -j $chainName 2>/dev/null; do :; done\n")
        sb.append("  \"\$BIN\" \$W -t \"\$TBL\" -I OUTPUT 1 -j $chainName 2>/dev/null || true\n")
        sb.append("}\n")
        sb.append("batch_c3_cmd() {\n")
        sb.append("  ACTION=\"\$1\"\n")
        sb.append("  LIST_FILE=\"\$2\"\n")
        sb.append("  [ -s \"\$LIST_FILE\" ] || return 0\n")
        sb.append("  CNT=0\n")
        sb.append("  while read -r PKG; do\n")
        sb.append("    [ -n \"\$PKG\" ] || continue\n")
        sb.append("    cmd connectivity set-package-networking-enabled \"\$ACTION\" \"\$PKG\" >/dev/null 2>&1 &\n")
        sb.append("    CNT=\$((CNT + 1))\n")
        sb.append("    if [ \$((CNT % 8)) -eq 0 ]; then wait; fi\n")
        sb.append("  done < \"\$LIST_FILE\"\n")
        sb.append("  wait\n")
        sb.append("}\n")
        sb.append("sync_chain3() {\n")
        sb.append("  NEXT_LIST=\"\$1\"\n")
        sb.append("  CUR_LIST=\"\$DIR/cur_chain3.list\"\n")
        sb.append("  cmd connectivity help 2>/dev/null | grep -q 'set-chain3-enabled' || return 0\n")
        sb.append("  if [ ! -s \"\$NEXT_LIST\" ]; then\n")
        sb.append("    batch_c3_cmd true \"\$CUR_LIST\"\n")
        sb.append("    cmd connectivity set-chain3-enabled false >/dev/null 2>&1 || true\n")
        sb.append("    : > \"\$CUR_LIST\"\n")
        sb.append("    return 0\n")
        sb.append("  fi\n")
        sb.append("  UNBLOCK_TMP=\"\$DIR/_unb.tmp\"\n")
        sb.append("  BLOCK_TMP=\"\$DIR/_blk.tmp\"\n")
        sb.append("  if [ -s \"\$CUR_LIST\" ]; then\n")
        sb.append("    grep -Fvx -f \"\$NEXT_LIST\" \"\$CUR_LIST\" > \"\$UNBLOCK_TMP\" 2>/dev/null || true\n")
        sb.append("    grep -Fvx -f \"\$CUR_LIST\" \"\$NEXT_LIST\" > \"\$BLOCK_TMP\" 2>/dev/null || true\n")
        sb.append("  else\n")
        sb.append("    : > \"\$UNBLOCK_TMP\"\n")
        sb.append("    cp \"\$NEXT_LIST\" \"\$BLOCK_TMP\" 2>/dev/null || : > \"\$BLOCK_TMP\"\n")
        sb.append("  fi\n")
        sb.append("  CUR=\"\$(cmd connectivity get-chain3-enabled 2>/dev/null || true)\"\n")
        sb.append("  if echo \"\$CUR\" | grep -qiE '(enabled|^true\$)' && ! echo \"\$CUR\" | grep -qiE 'disabled|false'; then\n")
        sb.append("    batch_c3_cmd true \"\$UNBLOCK_TMP\"\n")
        sb.append("    batch_c3_cmd false \"\$BLOCK_TMP\"\n")
        sb.append("  else\n")
        sb.append("    if cmd connectivity set-chain3-enabled true >/dev/null 2>&1; then\n")
        sb.append("      batch_c3_cmd true \"\$UNBLOCK_TMP\"\n")
        sb.append("      batch_c3_cmd false \"\$NEXT_LIST\"\n")
        sb.append("    fi\n")
        sb.append("  fi\n")
        sb.append("  cp \"\$NEXT_LIST\" \"\$CUR_LIST\" 2>/dev/null || : > \"\$CUR_LIST\"\n")
        sb.append("  rm -f \"\$UNBLOCK_TMP\" \"\$BLOCK_TMP\"\n")
        sb.append("}\n")
        sb.append("apply_state() {\n")
        sb.append("  UIDS=\"\$1\"\n")
        sb.append("  NEXT_C3=\"\$2\"\n")
        sb.append("  apply_table iptables iptables-restore filter \"REJECT --reject-with icmp-port-unreachable\" \"\$UIDS\"\n")
        sb.append("  apply_table iptables iptables-restore mangle DROP \"\$UIDS\"\n")
        sb.append("  apply_table ip6tables ip6tables-restore filter \"REJECT --reject-with icmp6-port-unreachable\" \"\$UIDS\"\n")
        sb.append("  apply_table ip6tables ip6tables-restore mangle DROP \"\$UIDS\"\n")
        sb.append("  sync_chain3 \"\$NEXT_C3\"\n")
        sb.append("}\n")
        sb.append("EOF_COMMON\n")

        for (state in plan.states) {
            val c3File = "$SCHED_DIR/state_${state.id}_c3.list"
            if (state.chain3Packages.isEmpty()) {
                sb.append(": > \"$c3File\"\n")
            } else {
                sb.append("cat <<'EOF_C3_${state.id}' > \"$c3File\"\n")
                state.chain3Packages.forEach { sb.append(it).append('\n') }
                sb.append("EOF_C3_${state.id}\n")
            }
            val uidsStr = state.blockedUids.joinToString(" ")
            sb.append("cat <<'EOF_ST_${state.id}' > \"$SCHED_DIR/state_${state.id}.sh\"\n")
            sb.append(". \"$SCHED_DIR/apply_common.sh\"\n")
            sb.append("apply_state \"$uidsStr\" \"$c3File\"\n")
            sb.append("EOF_ST_${state.id}\n")
        }

        sb.append("cat <<'EOF_DAEMON' > \"$SCHED_DIR/daemon.sh\"\n")
        sb.append("export PATH=/system/bin:/system/xbin:/vendor/bin:\$PATH\n")
        sb.append("export DIR=\"$SCHED_DIR\"\n")
        // 脱离应用 cgroup 与 freezer，防止 ColorOS o-stop / Hans / Thanox 强停或冻结守护进程
        sb.append("for CG in /sys/fs/cgroup/cgroup.procs /dev/freezer/cgroup.procs /dev/cpuset/cgroup.procs /dev/cpuctl/cgroup.procs /dev/memcg/cgroup.procs /dev/blkio/cgroup.procs; do\n")
        sb.append("  [ -w \"\$CG\" ] && echo \"\$\$\" > \"\$CG\" 2>/dev/null || true\n")
        sb.append("done\n")
        sb.append("[ -w /proc/self/oom_score_adj ] && echo -1000 > /proc/self/oom_score_adj 2>/dev/null || true\n")
        sb.append("echo \"\$\$\" > \"\$DIR/daemon.pid\"\n")
        sb.append("LAST_STATE=\"\$(cat \"\$DIR/cur_state.txt\" 2>/dev/null || true)\"\n")
        sb.append("while [ -f \"\$DIR/daemon.pid\" ] && [ \"\$(cat \"\$DIR/daemon.pid\" 2>/dev/null)\" = \"\$\$\" ]; do\n")
        sb.append("  NOW_INFO=\"\$(date '+%u %H %M %S' 2>/dev/null || true)\"\n")
        sb.append("  if [ -z \"\$NOW_INFO\" ]; then sleep 5; continue; fi\n")
        sb.append("  set -- \$NOW_INFO\n")
        sb.append("  DOW=\"\${1#0}\"; [ -z \"\$DOW\" ] && DOW=1\n")
        sb.append("  HH=\"\${2#0}\"; [ -z \"\$HH\" ] && HH=0\n")
        sb.append("  MM=\"\${3#0}\"; [ -z \"\$MM\" ] && MM=0\n")
        sb.append("  SS=\"\${4#0}\"; [ -z \"\$SS\" ] && SS=0\n")
        sb.append("  WMIN=\$(( (DOW - 1) * 1440 + HH * 60 + MM ))\n")
        sb.append("  FIRST_W=\"\"\n")
        sb.append("  LAST_S=\"\"\n")
        sb.append("  DESIRED=\"\"\n")
        sb.append("  NEXT_W=\"\"\n")
        sb.append("  while read -r EW ES; do\n")
        sb.append("    [ -n \"\$EW\" ] && [ -n \"\$ES\" ] || continue\n")
        sb.append("    if [ -z \"\$FIRST_W\" ]; then FIRST_W=\"\$EW\"; fi\n")
        sb.append("    LAST_S=\"\$ES\"\n")
        sb.append("    if [ \"\$EW\" -le \"\$WMIN\" ]; then\n")
        sb.append("      DESIRED=\"\$ES\"\n")
        sb.append("    elif [ -z \"\$NEXT_W\" ]; then\n")
        sb.append("      NEXT_W=\"\$EW\"\n")
        sb.append("    fi\n")
        sb.append("  done < \"\$DIR/schedule.tab\"\n")
        sb.append("  if [ -z \"\$DESIRED\" ]; then DESIRED=\"\$LAST_S\"; fi\n")
        sb.append("  if [ -n \"\$DESIRED\" ] && [ \"\$DESIRED\" != \"\$LAST_STATE\" ] && [ -f \"\$DIR/state_\${DESIRED}.sh\" ]; then\n")
        sb.append("    if sh \"\$DIR/state_\${DESIRED}.sh\" >\"\$DIR/last_err.log\" 2>&1; then\n")
        sb.append("      rm -f \"\$DIR/last_err.log\"\n")
        sb.append("      LAST_STATE=\"\$DESIRED\"\n")
        sb.append("      printf '%s\\n' \"\$LAST_STATE\" > \"\$DIR/cur_state.txt\"\n")
        sb.append("      log -t NotOnline \"root_sched switched state=\$LAST_STATE wmin=\$WMIN\" >/dev/null 2>&1 || true\n")
        sb.append("    else\n")
        sb.append("      log -t NotOnline \"root_sched FAILED state=\$DESIRED wmin=\$WMIN\" >/dev/null 2>&1 || true\n")
        sb.append("    fi\n")
        sb.append("  fi\n")
        sb.append("  if [ -n \"\$NEXT_W\" ]; then\n")
        sb.append("    DIFF_MIN=\$(( NEXT_W - WMIN ))\n")
        sb.append("  elif [ -n \"\$FIRST_W\" ]; then\n")
        sb.append("    DIFF_MIN=\$(( 10080 - WMIN + FIRST_W ))\n")
        sb.append("  else\n")
        sb.append("    DIFF_MIN=1\n")
        sb.append("  fi\n")
        sb.append("  if [ \"\$DIFF_MIN\" -le 0 ]; then DIFF_MIN=1; fi\n")
        sb.append("  WAIT_SEC=\$(( DIFF_MIN * 60 - SS ))\n")
        sb.append("  if [ \"\$WAIT_SEC\" -lt 1 ]; then WAIT_SEC=1; fi\n")
        sb.append("  if [ \"\$WAIT_SEC\" -gt 10 ]; then WAIT_SEC=10; fi\n")
        sb.append("  sleep \"\$WAIT_SEC\"\n")
        sb.append("done\n")
        sb.append("EOF_DAEMON\n")

        sb.append("chmod 700 \"$SCHED_DIR/daemon.sh\" \"$SCHED_DIR/apply_common.sh\" \"$SCHED_DIR\"/state_*.sh 2>/dev/null || true\n")
        // 必须重定向全部三个标准文件描述符，防止 su 管道因继承 stdout/stderr 而阻塞
        sb.append("if command -v setsid >/dev/null 2>&1; then\n")
        sb.append("  setsid sh \"$SCHED_DIR/daemon.sh\" </dev/null >/dev/null 2>&1 &\n")
        sb.append("else\n")
        sb.append("  nohup sh \"$SCHED_DIR/daemon.sh\" </dev/null >/dev/null 2>&1 &\n")
        sb.append("fi\n")
        return sb.toString()
    }
}
