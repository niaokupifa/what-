package com.whatorb.app.dict

data class CollocationEntry(
    val synonyms: List<String>,
    val collocations: List<String>
)

/**
 * Curated graduate/考研/IELTS/TOEFL academic synonym upgrades and high-frequency collocations.
 */
object AcademicCollocations {

    private val DATA: Map<String, CollocationEntry> = mapOf(
        "important" to CollocationEntry(
            listOf("crucial", "vital", "pivotal", "paramount"),
            listOf("play a pivotal role in", "of paramount importance")
        ),
        "mitigate" to CollocationEntry(
            listOf("alleviate", "ease", "attenuate", "lessen"),
            listOf("mitigate the risk", "mitigate adverse effects")
        ),
        "ubiquitous" to CollocationEntry(
            listOf("omnipresent", "pervasive", "universal"),
            listOf("ubiquitous presence", "become ubiquitous in daily life")
        ),
        "ephemeral" to CollocationEntry(
            listOf("transient", "fleeting", "short-lived", "momentary"),
            listOf("ephemeral beauty", "ephemeral trend")
        ),
        "paradigm" to CollocationEntry(
            listOf("framework", "archetype", "model"),
            listOf("paradigm shift", "dominant paradigm")
        ),
        "pragmatic" to CollocationEntry(
            listOf("practical", "realistic", "utilitarian"),
            listOf("take a pragmatic approach", "pragmatic solution")
        ),
        "significant" to CollocationEntry(
            listOf("substantial", "considerable", "profound", "notable"),
            listOf("statistically significant", "significant breakthrough")
        ),
        "increase" to CollocationEntry(
            listOf("surge", "escalate", "amplify", "augment"),
            listOf("sharp increase in", "increase exponentially")
        ),
        "decrease" to CollocationEntry(
            listOf("diminish", "dwindle", "decline", "curtail"),
            listOf("marked decrease", "decrease substantially")
        ),
        "change" to CollocationEntry(
            listOf("transform", "alter", "modify", "revolutionize"),
            listOf("undergo profound changes", "drastic change")
        ),
        "problem" to CollocationEntry(
            listOf("dilemma", "predicament", "obstacle", "bottleneck"),
            listOf("address the root problem", "pose a pressing problem")
        ),
        "solve" to CollocationEntry(
            listOf("resolve", "tackle", "remedy", "rectify"),
            listOf("tackle the issue", "resolve a dispute")
        ),
        "cause" to CollocationEntry(
            listOf("trigger", "induce", "engender", "give rise to"),
            listOf("root cause of", "trigger a chain reaction")
        ),
        "result" to CollocationEntry(
            listOf("consequence", "outcome", "ramification", "aftermath"),
            listOf("inevitable consequence", "yield promising results")
        ),
        "show" to CollocationEntry(
            listOf("demonstrate", "illustrate", "reveal", "manifest"),
            listOf("empirical data demonstrate", "manifest a clear trend")
        ),
        "think" to CollocationEntry(
            listOf("contend", "assert", "postulate", "maintain"),
            listOf("critics contend that", "widely held view")
        ),
        "good" to CollocationEntry(
            listOf("beneficial", "advantageous", "favorable", "exemplary"),
            listOf("yield beneficial outcomes", "conducive to growth")
        ),
        "bad" to CollocationEntry(
            listOf("detrimental", "adverse", "deleterious", "unfavorable"),
            listOf("detrimental impact on", "adverse conditions")
        ),
        "support" to CollocationEntry(
            listOf("advocate", "endorse", "bolster", "corroborate"),
            listOf("corroborate the hypothesis", "bolster confidence")
        ),
        "oppose" to CollocationEntry(
            listOf("contradict", "refute", "challenge", "object to"),
            listOf("strongly refute the claim", "stiff opposition")
        ),
        "complex" to CollocationEntry(
            listOf("intricate", "multifaceted", "convoluted", "elaborate"),
            listOf("intricate interplay", "multifaceted issue")
        ),
        "clear" to CollocationEntry(
            listOf("explicit", "lucid", "unambiguous", "evident"),
            listOf("make it explicit", "clear-cut distinction")
        ),
        "ambiguous" to CollocationEntry(
            listOf("vague", "equivocal", "obscure", "unclear"),
            listOf("morally ambiguous", "ambiguous wording")
        ),
        "resilient" to CollocationEntry(
            listOf("robust", "adaptable", "tenacious", "durable"),
            listOf("resilient economy", "build resilience against")
        ),
        "inevitable" to CollocationEntry(
            listOf("unavoidable", "inescapable", "inexorable"),
            listOf("inevitable outcome", "seemingly inevitable")
        ),
        "innovative" to CollocationEntry(
            listOf("groundbreaking", "pioneering", "cutting-edge", "novel"),
            listOf("innovative breakthrough", "pioneering research")
        ),
        "perspective" to CollocationEntry(
            listOf("viewpoint", "standpoint", "outlook", "angle"),
            listOf("from a broader perspective", "put things into perspective")
        ),
        "contradict" to CollocationEntry(
            listOf("refute", "belie", "negate", "run counter to"),
            listOf("directly contradict", "self-contradictory")
        ),
        "serendipity" to CollocationEntry(
            listOf("fortuity", "fluke", "happy coincidence"),
            listOf("pure serendipity", "a stroke of serendipity")
        )
    )

    fun formatForWord(word: String): String? {
        val entry = DATA[word.trim().lowercase()] ?: return null
        val sb = StringBuilder()
        if (entry.synonyms.isNotEmpty()) {
            sb.append("🔁 高分同义：").append(entry.synonyms.joinToString(" · "))
        }
        if (entry.collocations.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append("✍️ 常用搭配：").append(entry.collocations.joinToString(" / "))
        }
        return sb.toString()
    }
}
