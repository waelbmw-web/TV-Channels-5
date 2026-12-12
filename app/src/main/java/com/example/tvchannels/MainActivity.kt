package com.example.tvchannels

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private val vm: ChannelsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF64B5F6),
                    background = Color(0xFF0B0F17),
                    surface = Color(0xFF161C28)
                )
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    val current = vm.playing
                    if (current != null) {
                        PlayerScreen(
                            channel = current,
                            onClose = { vm.playing = null },
                            onStep = { vm.step(it) },
                            onFail = { vm.markDead(it.url) }
                        )
                    } else {
                        HomeScreen(vm)
                    }
                }
            }
        }
    }
}

/** إطار أزرق يظهر عند وصول التركيز بجهاز التحكم عن بعد. */
@Composable
fun Modifier.focusBorder(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused }
        .then(
            if (focused) Modifier.border(2.dp, Color(0xFF64B5F6), RoundedCornerShape(8.dp))
            else Modifier
        )
}

/** صندوق بحث صغير. */
@Composable
fun SmallSearch(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(34.dp)
            .background(Color(0xFF1E2636), RoundedCornerShape(17.dp))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(16.dp))
        Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            if (value.isEmpty()) Text("بحث", color = Color.Gray, fontSize = 13.sp)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun HomeScreen(vm: ChannelsViewModel) {
    // فحص القنوات المطابقة للبحث بعد توقف الكتابة
    LaunchedEffect(vm.query) {
        delay(600)
        vm.checkMatching()
    }

    val categoryFocus = remember { FocusRequester() }
    val channelFocus = remember { FocusRequester() }

    // بعد اختيار دولة ينتقل التركيز إلى عمود التصنيفات
    LaunchedEffect(vm.selectedCountry) {
        if (vm.selectedCountry != null) {
            delay(150)
            runCatching { categoryFocus.requestFocus() }
        }
    }
    // بعد اختيار تصنيف ينتقل التركيز إلى أول قناة عاملة
    LaunchedEffect(vm.selectedCategory) {
        if (vm.selectedCategory != null) {
            withTimeoutOrNull(20_000) { snapshotFlow { vm.visibleChannels.isNotEmpty() }.first { it } }
            delay(100)
            runCatching { channelFocus.requestFocus() }
        }
    }
    // زر الرجوع يغلق آخر عمود مفتوح
    BackHandler(enabled = vm.selectedCountry != null) { vm.backLevel() }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        // الصف العلوي: العنوان + بحث صغير + تحديث
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                "قنواتي",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            SmallSearch(vm.query, { vm.query = it }, Modifier.weight(1f))
            IconButton(onClick = { vm.load() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = Color.White)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            FilterChip(
                selected = vm.onlyFavorites,
                onClick = { vm.onlyFavorites = !vm.onlyFavorites },
                label = { Text("المفضلة", fontSize = 12.sp) }
            )
            FilterChip(
                selected = vm.sourceUrl == PRESET_SOURCES[1].url,
                onClick = {
                    vm.setSource(
                        if (vm.sourceUrl == PRESET_SOURCES[1].url) PRESET_SOURCES[0].url
                        else PRESET_SOURCES[1].url
                    )
                },
                label = { Text("العربية فقط", fontSize = 12.sp) }
            )
            FilterChip(
                selected = vm.onlyWorking,
                onClick = { vm.onlyWorking = !vm.onlyWorking },
                label = { Text("العاملة فقط", fontSize = 12.sp) }
            )
            if (vm.checking) {
                Text(
                    "جارٍ الفحص...",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
        }

        Box(Modifier.fillMaxSize()) {
            when {
                vm.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                vm.error != null -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(vm.error!!, color = Color.White, textAlign = TextAlign.Center)
                    Button(onClick = { vm.load() }, modifier = Modifier.padding(top = 12.dp)) {
                        Text("إعادة المحاولة")
                    }
                }
                else -> {
                    // أعمدة ضيقة تظهر تدريجياً: الدول | التصنيفات | القنوات
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EntryColumn(
                            entries = vm.countryEntries,
                            selectedKey = vm.selectedCountry,
                            hint = "لا توجد دول",
                            modifier = Modifier.width(150.dp),
                            focusRequester = null,
                            onClick = { vm.selectCountry(it) }
                        )
                        if (vm.selectedCountry != null) {
                            EntryColumn(
                                entries = vm.categoryEntries,
                                selectedKey = vm.selectedCategory,
                                hint = "لا توجد تصنيفات",
                                modifier = Modifier.width(150.dp),
                                focusRequester = categoryFocus,
                                onClick = { vm.selectCategory(it) }
                            )
                        }
                        if (vm.selectedCategory != null || vm.query.isNotBlank()) {
                            ChannelColumn(vm, channelFocus, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private fun countText(total: Int, ok: Int, checked: Int) =
    if (checked == 0) "$total" else "$ok/$total"

@Composable
fun EntryColumn(
    entries: List<Entry>,
    selectedKey: String?,
    hint: String,
    modifier: Modifier,
    focusRequester: FocusRequester?,
    onClick: (String) -> Unit
) {
    Box(modifier.fillMaxHeight().background(Color(0xFF0F141E), RoundedCornerShape(8.dp))) {
        if (entries.isEmpty()) {
            Text(hint, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(4.dp)
            ) {
                items(entries, key = { it.key }) { e ->
                    val selected = e.key == selectedKey
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (focusRequester != null && e.key == entries.first().key)
                                    Modifier.focusRequester(focusRequester)
                                else Modifier
                            )
                            .focusBorder()
                            .background(
                                if (selected) Color(0xFF1F4E79) else Color(0xFF1A2231),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { onClick(e.key) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        e.flag?.let { Text(it, fontSize = 16.sp, modifier = Modifier.padding(end = 6.dp)) }
                        Text(
                            e.title,
                            color = Color.White,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            countText(e.total, e.ok, e.checked),
                            color = Color(0xFF90CAF9),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelColumn(vm: ChannelsViewModel, focusRequester: FocusRequester, modifier: Modifier) {
    val list = vm.visibleChannels
    Box(modifier.fillMaxSize().background(Color(0xFF0F141E), RoundedCornerShape(8.dp))) {
        if (list.isEmpty()) {
            val hint = when {
                vm.checking -> "جارٍ البحث عن القنوات العاملة..."
                vm.selectedCategory == null && vm.query.isBlank() -> "اختر تصنيفاً"
                else -> "لا توجد قنوات عاملة"
            }
            Text(
                hint,
                color = Color.Gray,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(8.dp)
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(4.dp)
            ) {
                items(list, key = { it.url }) { ch ->
                    ChannelRow(
                        modifier = if (ch.url == list.first().url) Modifier.focusRequester(focusRequester) else Modifier,
                        channel = ch,
                        favorite = ch.url in vm.favorites,
                        onClick = { vm.playing = ch },
                        onFavorite = { vm.toggleFavorite(ch) }
                    )
                }
            }
        }
    }
}

@Composable
fun ChannelRow(
    modifier: Modifier = Modifier,
    channel: Channel,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit
) {
    Row(
        modifier
            .fillMaxWidth()
            .focusBorder()
            .background(Color(0xFF1A2231), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(34.dp)
                .background(Color(0xFF222B3B), RoundedCornerShape(6.dp))
        ) {
            AsyncImage(
                model = channel.logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(3.dp)
            )
        }
        Text(
            channel.name,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp).weight(1f)
        )
        IconButton(onClick = onFavorite, modifier = Modifier.size(30.dp)) {
            Icon(
                if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "مفضلة",
                tint = if (favorite) Color(0xFFFF5252) else Color.LightGray,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
