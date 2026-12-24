package com.whatorb.app.graph

data class MorphemePart(
    val piece: String,
    val meaning: String,
    val kind: String // "前缀" | "词根" | "后缀"
)

data class MorphAnalysis(
    val word: String,
    val rootKey: String?,
    val rootMeaning: String?,
    val parts: List<MorphemePart>,
    val cognates: List<String>
)

/**
 * Offline academic English prefix / Latin-Greek root / suffix analyzer + cognate family finder.
 */
object MorphRootAnalyzer {

    private val PREFIXES = listOf(
        "counter" to "反对/相对",
        "contra" to "相反/对抗",
        "trans" to "跨越/转变",
        "inter" to "在…之间",
        "super" to "超越/在上方",
        "under" to "在下方/不足",
        "multi" to "多/复合",
        "micro" to "微/小",
        "macro" to "宏大",
        "over" to "过度/在上方",
        "anti" to "反/抗",
        "auto" to "自动/自身",
        "para" to "旁/超越/辅助",
        "poly" to "多",
        "mono" to "单一",
        "tele" to "远距离",
        "semi" to "半",
        "fore" to "预先/在前",
        "post" to "在…之后",
        "pre" to "预先/在前",
        "pro" to "向前/支持",
        "con" to "共同/加强",
        "com" to "共同/一起",
        "col" to "共同",
        "cor" to "共同",
        "dis" to "否定/分离",
        "mis" to "错误",
        "non" to "非/不",
        "sub" to "在下方/次级",
        "per" to "贯穿/彻底",
        "epi" to "在…之上/短暂",
        "bio" to "生命",
        "geo" to "地理/地球",
        "re" to "再/回/反",
        "de" to "向下/去除",
        "ex" to "向外/前任",
        "in" to "向内/否定",
        "im" to "向内/否定",
        "un" to "不/相反",
        "co" to "共同"
    )

    private val ROOTS = listOf(
        "spect" to "看/观察",
        "spic" to "看",
        "dict" to "说/断言",
        "duct" to "引导",
        "duc" to "引导",
        "miss" to "送/发射",
        "mit" to "送/发",
        "port" to "运送/携带",
        "vis" to "看/视觉",
        "vid" to "看",
        "fer" to "带来/承载",
        "ject" to "投掷/抛",
        "press" to "压/迫",
        "tract" to "拉/拖",
        "rupt" to "打破/断裂",
        "script" to "写",
        "scrib" to "写",
        "graph" to "写/画",
        "gram" to "文字/图",
        "phon" to "声音",
        "chron" to "时间",
        "morph" to "形态",
        "path" to "感受/痛苦",
        "phil" to "爱",
        "ced" to "行走/让步",
        "ceed" to "走",
        "cess" to "走/过程",
        "vert" to "转向",
        "vers" to "转向",
        "tend" to "伸展/趋向",
        "tens" to "拉紧",
        "tain" to "保持/握住",
        "pos" to "放置",
        "pon" to "放置",
        "struct" to "建造/结构",
        "flect" to "弯曲",
        "flex" to "弯曲",
        "flu" to "流动",
        "gress" to "步/前进",
        "grad" to "步/等级",
        "cred" to "信任",
        "viv" to "生命/活",
        "vit" to "生命",
        "voc" to "呼喊/声音",
        "vok" to "唤起",
        "gen" to "产生/基因",
        "cogn" to "认知/知道",
        "gnos" to "认识",
        "cept" to "拿取/领会",
        "cap" to "抓/容纳",
        "fac" to "做/制造",
        "fect" to "做/作用",
        "fic" to "做",
        "curs" to "跑/流动",
        "cur" to "跑/发生",
        "pend" to "悬挂/花费",
        "pens" to "称量/花费",
        "puls" to "推动",
        "pel" to "推动",
        "sign" to "标记/信号",
        "sist" to "站立/坚持",
        "stat" to "站立/状态",
        "form" to "形状",
        "nov" to "新",
        "equ" to "相等",
        "fin" to "界限/结束",
        "sens" to "感觉",
        "sent" to "感觉",
        "spir" to "呼吸/精神",
        "val" to "价值/强壮",
        "vac" to "空",
        "ver" to "真实",
        "aud" to "听",
        "log" to "言/学科",
        "mitig" to "缓和/减轻",
        "ubiq" to "处处/普遍",
        "pragm" to "实践/务实",
        "digm" to "展示/范例",
        "hemer" to "一日/短暂"
    )

    private val SUFFIXES = listOf(
        "ation" to "名词后缀(过程/结果)",
        "ition" to "名词后缀",
        "tion" to "名词后缀(行为/状态)",
        "sion" to "名词后缀",
        "ment" to "名词后缀(结果/手段)",
        "ness" to "名词后缀(性质)",
        "ity" to "名词后缀(性质)",
        "able" to "形容词(可…的)",
        "ible" to "形容词(可…的)",
        "ious" to "形容词(充满…的)",
        "ous" to "形容词(具有…性质)",
        "ive" to "形容词(有…倾向的)",
        "ful" to "形容词(充满…的)",
        "less" to "形容词(无…的)",
        "ist" to "名词(…家/主义者)",
        "ism" to "名词(…主义/现象)",
        "ize" to "动词(使…化)",
        "ify" to "动词(使成为)",
        "ate" to "动词/形容词后缀",
        "al" to "形容词(…的)",
        "ic" to "形容词(…的)",
        "ly" to "副词后缀",
        "er" to "名词(人/物)",
        "or" to "名词(人/物)"
    )

    /**
     * Curated high-value graduate cognates for instant offline constellation display
     * even before querying SQLite.
     */
    private val CURATED_FAMILIES: Map<String, List<String>> = mapOf(
        "spect" to listOf("perspective", "inspect", "prospect", "retrospect", "spectacle", "suspect"),
        "dict" to listOf("predict", "contradict", "verdict", "dictate", "indict", "addict"),
        "duct" to listOf("conduct", "deduct", "induce", "produce", "reduce", "abduct"),
        "mit" to listOf("transmit", "submit", "emit", "omit", "permit", "commit"),
        "miss" to listOf("dismiss", "mission", "commission", "remission", "intermission", "submission"),
        "port" to listOf("transport", "export", "import", "portable", "support", "deport"),
        "vis" to listOf("vision", "visible", "revise", "supervise", "improvise", "envision"),
        "fer" to listOf("confer", "defer", "infer", "prefer", "refer", "transfer"),
        "ject" to listOf("project", "reject", "inject", "object", "subject", "trajectory"),
        "tract" to listOf("abstract", "attract", "contract", "distract", "extract", "retract"),
        "rupt" to listOf("disrupt", "abrupt", "corrupt", "erupt", "interrupt", "bankrupt"),
        "scrib" to listOf("describe", "prescribe", "subscribe", "inscribe", "transcribe", "ascribe"),
        "script" to listOf("manuscript", "transcript", "postscript", "prescription", "inscription", "scripture"),
        "vert" to listOf("convert", "divert", "invert", "revert", "subvert", "extrovert"),
        "vers" to listOf("diverse", "reverse", "adverse", "controversy", "universal", "versatile"),
        "struct" to listOf("construct", "destruct", "instruct", "obstruct", "infrastructure", "restructure"),
        "cred" to listOf("credible", "incredible", "credit", "credential", "discredit", "credulous"),
        "cogn" to listOf("cognition", "recognize", "cognizant", "incognito", "precognition", "cognitive"),
        "cept" to listOf("concept", "accept", "except", "intercept", "perceive", "deception"),
        "sist" to listOf("persist", "resist", "consist", "insist", "assist", "subsist"),
        "chron" to listOf("chronic", "chronicle", "synchronize", "anachronism", "chronology", "chronometer"),
        "morph" to listOf("metamorphosis", "amorphous", "morphology", "polymorphic", "anthropomorphic"),
        "flu" to listOf("fluent", "influence", "fluctuate", "affluent", "superfluous", "confluence"),
        "grad" to listOf("gradual", "degrade", "upgrade", "retrograde", "gradient", "graduate"),
        "gress" to listOf("progress", "regress", "transgress", "digress", "aggressive", "congress"),
        "spir" to listOf("inspire", "aspire", "conspire", "expire", "perspire", "respiration")
    )

    fun analyze(rawWord: String, extraCognates: List<String> = emptyList()): MorphAnalysis? {
        val word = rawWord.trim().lowercase().replace(Regex("[^a-z]"), "")
        if (word.length < 4) return null

        val parts = ArrayList<MorphemePart>()
        var matchedPrefix: Pair<String, String>? = null
        for ((p, meaning) in PREFIXES) {
            if (word.startsWith(p) && word.length - p.length >= 3) {
                matchedPrefix = p to meaning
                break
            }
        }

        var matchedSuffix: Pair<String, String>? = null
        for ((s, meaning) in SUFFIXES) {
            if (word.endsWith(s) && word.length - s.length >= 3) {
                matchedSuffix = s to meaning
                break
            }
        }

        // Find strongest matching root inside the word
        var matchedRoot: Pair<String, String>? = null
        for ((r, meaning) in ROOTS) {
            if (word.contains(r)) {
                matchedRoot = r to meaning
                break
            }
        }

        if (matchedPrefix == null && matchedRoot == null && matchedSuffix == null) {
            return null
        }

        matchedPrefix?.let { parts.add(MorphemePart("${it.first}-", it.second, "前缀")) }
        matchedRoot?.let { parts.add(MorphemePart(it.first, it.second, "词根")) }
        matchedSuffix?.let { parts.add(MorphemePart("-${it.first}", it.second, "后缀")) }

        val cognates = LinkedHashSet<String>()
        matchedRoot?.first?.let { rk ->
            CURATED_FAMILIES[rk]?.forEach { c ->
                if (!c.equals(word, true)) cognates.add(c)
            }
        }
        extraCognates.forEach { c ->
            if (!c.equals(word, true)) cognates.add(c)
        }

        return MorphAnalysis(
            word = word,
            rootKey = matchedRoot?.first,
            rootMeaning = matchedRoot?.second,
            parts = parts,
            cognates = cognates.take(6)
        )
    }

    fun formatCompact(analysis: MorphAnalysis): String {
        val breakdown = analysis.parts.joinToString(" + ") { "${it.piece}(${it.meaning})" }
        val sb = StringBuilder("🧬 词根拆解：").append(breakdown)
        if (analysis.cognates.isNotEmpty()) {
            sb.append("\n同根词族：").append(analysis.cognates.joinToString(" · "))
        }
        return sb.toString()
    }
}
