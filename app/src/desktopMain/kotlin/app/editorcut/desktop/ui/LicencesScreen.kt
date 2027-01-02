package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.SOURCE_URL
import app.editorcut.desktop.legal.LegalPart
import app.editorcut.desktop.legal.LegalParts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** "Open-source licences": every part of the app made by others, with its full licence text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LicencesScreen(onBack: () -> Unit, resources: File? = LegalParts.resourcesDir()) {
    var part by remember { mutableStateOf(LegalParts.all.first()) }
    var file by remember { mutableStateOf(part.files.first()) }
    fun show(p: LegalPart) { part = p; file = p.files.first() }
    Column(Modifier.fillMaxSize().padding(start = 40.dp, top = 32.dp, end = 32.dp, bottom = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Open-source licences"), style = MaterialTheme.typography.headlineMedium)
                Text(tr("EditorCut is built with the work of many people. Thank you!"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = onBack) { Text(tr("Back to Settings")) }
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.weight(1f)) {
            val list = rememberLazyListState()
            Box(Modifier.width(320.dp).fillMaxHeight()) {
                LazyColumn(state = list, contentPadding = PaddingValues(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(LegalParts.all, key = { it.name }) { p ->
                        Surface(
                            color = if (p == part) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().clickable { show(p) }
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall)
                                Text(p.licence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                Text(part.name, style = MaterialTheme.typography.titleLarge)
                Text(tr("{0}. By {1}.", part.use, part.credit), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (part.files.first().startsWith("ffmpeg/") || part.files.first() == LegalParts.JAVA) {
                    SelectionContainer {
                        Text(tr("Exact source code: {0}", SOURCE_URL), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (part.files.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    part.files.forEach { f -> FilterChip(selected = f == file, onClick = { file = f }, label = { Text(LegalParts.title(f)) }) }
                }
                Spacer(Modifier.height(12.dp))
                val lines by produceState<List<String>?>(emptyList(), file) {
                    value = withContext(Dispatchers.IO) { LegalParts.read(file, resources) }
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val state = remember(file) { androidx.compose.foundation.lazy.LazyListState() }
                    Box(Modifier.fillMaxSize()) {
                        SelectionContainer {
                            LazyColumn(state = state, contentPadding = PaddingValues(16.dp)) {
                                items(lines ?: listOf(tr("This text is missing here. Please reinstall the app."))) {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
            }
        }
    }
}
