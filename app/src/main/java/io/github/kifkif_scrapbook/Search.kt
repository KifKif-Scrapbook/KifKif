package io.github.kifkif_scrapbook

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.Normalizer
import java.util.Locale

/**
 * Search across items. Matching ignores case and accents ("cafe" finds "Café",
 * "ecole" finds "École"), and common ligatures ("oeuvre" finds "œuvre").
 */
internal object ItemSearch {
    private val marks = Regex("\\p{Mn}+")

    /** Lowercase, without accents or ligatures, typographic apostrophes as plain ones. */
    fun fold(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
            .replace("œ", "oe").replace("æ", "ae").replace("ß", "ss")
            .replace('’', '\'').replace('ʼ', '\'')
        return marks.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
    }

    /** The words of a query, folded. Blank query: no words. */
    fun words(query: String): List<String> = fold(query).split(Regex("\\s+")).filter { it.isNotBlank() }

    /** True if every word of the query appears somewhere in the item (in any order). */
    fun matches(entry: Entry, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val text = fold(
            listOf(entry.title, entry.detail, entry.uri, entry.folder, entry.subfolder)
                .plus(entry.extraLinks)
                .joinToString("\n")
        )
        return words.all { it in text }
    }

    /** The items matching [query], newest first. */
    fun filter(entries: List<Entry>, query: String): List<Entry> {
        val w = words(query)
        return entries.filter { matches(it, w) }.sortedByDescending { it.created }
    }
}

/** The search field shown in the top bar while searching. Gets the keyboard right away. */
@Composable
internal fun SearchField(query: String, onChange: (String) -> Unit, font: FontFamily) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(fontFamily = font, fontSize = 22.sp, color = ink),
        cursorBrush = SolidColor(coral),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        modifier = Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Search", fontFamily = font, fontSize = 22.sp, color = ink.copy(alpha = 0.45f))
                inner()
            }
        }
    )
}
