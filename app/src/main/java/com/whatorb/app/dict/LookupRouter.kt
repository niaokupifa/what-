package com.whatorb.app.dict

import com.whatorb.app.data.LookupMode
import com.whatorb.app.lens.SentenceXRayAnalyzer

/** Single lookup order for the home search, selection popup and floating service. */
internal object LookupRouter {
    fun lookup(
        mode: LookupMode,
        query: String,
        mdx: (String) -> LocalLookupResult?,
        builtIn: (String) -> LocalLookupResult?,
        reverse: (String) -> LocalLookupResult?,
        sentence: (String) -> LocalLookupResult
    ): LocalLookupResult? {
        if (mode == LookupMode.AI_ONLY) return null
        val term = WordQueryParser.extractLookupTerm(query)
        if (term != null) {
            if (mode.usesMdx) mdx(term)?.let { return it }
            if (mode.usesBuiltIn) builtIn(term)?.let { return it }
        } else if (mode.usesBuiltIn) {
            WordQueryParser.extractChineseLookupTerm(query)?.let { return reverse(it) }
        }

        // Try a real entry before applying the heuristic. Even a four-word expression
        // or an English voice prompt can be a request for a single dictionary entry.
        return if (mode.usesBuiltIn && SentenceXRayAnalyzer.isSentence(query)) sentence(query) else null
    }
}
