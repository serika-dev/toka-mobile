package dev.serika.toka.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.SearchResponse
import dev.serika.toka.data.SearchUser
import dev.serika.toka.data.enc
import dev.serika.toka.data.mentionAt
import dev.serika.toka.data.rankMentions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** People to mention, while an @name is being typed. Goes right above the keyboard. */
@Composable
fun MentionBar(value: TextFieldValue, onValue: (TextFieldValue) -> Unit) {
    val store = LocalStore.current
    val typing = if (value.selection.collapsed) mentionAt(value.text, value.selection.end) else null
    val name = typing?.second
    var people by remember { mutableStateOf(emptyList<SearchUser>()) }
    LaunchedEffect(name) {
        if (name == null) return@LaunchedEffect
        // What's known narrows down at once; the answer replaces it.
        people = people.filter { it.username.startsWith(name, true) }
        delay(120)
        try {
            people = rankMentions(store.api.get<SearchResponse>("/api/search?type=users&q=${enc("@$name")}").users, name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Typing it out still works.
        }
    }
    AnimatedVisibility(name != null && people.isNotEmpty(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        LazyRow(Modifier.fillMaxWidth().padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(people, key = { it.id }) { p ->
                Row(
                    Modifier.animateItem().clip(RoundedCornerShape(18.dp)).background(C.raised).clickable(onClickLabel = "Mention") {
                        val from = mentionAt(value.text, value.selection.end)?.first ?: return@clickable
                        val put = "@${p.username} "
                        onValue(TextFieldValue(value.text.replaceRange(from, value.selection.end, put), TextRange(from + put.length)))
                    }.padding(start = 8.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
                    Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
                ) {
                    Avatar(p.avatar, p.name, 32.dp)
                    Column(Modifier.widthIn(max = 150.dp)) {
                        Text(p.name, style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("@${p.username}", style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
