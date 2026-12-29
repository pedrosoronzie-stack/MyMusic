package com.example.mymusic

import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp

fun SongItem.matches(query: String) =
    title.contains(query.trim(), ignoreCase = true) || artist.contains(query.trim(), ignoreCase = true)

/** A search box that stays hidden until you swipe down at the top of the list. */
@Composable
fun PullToSearch(
    query: String,
    onQuery: (String) -> Unit,
    hint: String,
    // The page puts the search box wherever it belongs in its header
    content: @Composable (searchBox: @Composable () -> Unit) -> Unit
) {
    var shown by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val typed by rememberUpdatedState(query)
    fun close() {
        onQuery("")
        shown = false
        focus.clearFocus()
    }
    val scroll = remember {
        object : NestedScrollConnection {
            // Scrolling back down the list hides an empty search box
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < -8f && typed.isEmpty()) shown = false
                return Offset.Zero
            }

            // Only a swipe the list couldn't use means we're already at the top
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 8f) shown = true
                return Offset.Zero
            }
        }
    }
    BackHandler(shown) { close() }
    val searchBox: @Composable () -> Unit = {
        AnimatedVisibility(shown) {
            BasicTextField(
                query, onQuery, Modifier.fillMaxWidth().padding(top = 12.dp),
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                cursorBrush = SolidColor(Color(0xFF1DB954)),
                decorationBox = { field ->
                    Row(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x26FFFFFF)).height(40.dp)
                            .padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Search, null, tint = Color.White)
                        Box(Modifier.weight(1f).padding(start = 10.dp)) {
                            if (query.isEmpty()) Text(hint, color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold)
                            field()
                        }
                        IconButton(onClick = ::close) {
                            Icon(Icons.Filled.Close, "Close search", tint = Color.White)
                        }
                    }
                }
            )
        }
    }
    Box(Modifier.fillMaxSize().nestedScroll(scroll)) { content(searchBox) }
}