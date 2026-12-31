package com.gtarayici.browser.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.search.SearchEngine
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.components.isDefaultBrowser
import com.gtarayici.browser.ui.components.rememberDefaultBrowserRequest
import com.gtarayici.browser.ui.designsystem.GlassBackdrop

/** Konuşmanın bir adımı: tarayıcının sözü; yanıtlanınca kullanıcının seçimi sağda baloncuk olarak kalır. */
private enum class Step(val text: Int) {
    HELLO(R.string.welcome_hello),
    ENGINE(R.string.welcome_engine),
    LOOK(R.string.welcome_look),
    DEFAULT(R.string.welcome_default),
    READY(R.string.welcome_ready),
}

/**
 * İlk açılışta bir kez gösterilen karşılama: tarayıcı kendini tanıtır ve üç kısa soru sorar (arama motoru, görünüm,
 * varsayılan tarayıcı). Her adımda "Geç" vardır; hiçbir soru yanıtlanmasa da her şey çalışır.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit, onSearch: () -> Unit = onDone, onGuide: () -> Unit = onDone) {
    val context = LocalContext.current
    val settings = context.components.settings
    var step by rememberSaveable { mutableStateOf(Step.HELLO) }
    // Verilen yanıtlar, adımların sırasıyla.
    var answers by rememberSaveable { mutableStateOf(listOf<String>()) }
    val answer: (String) -> Unit = {
        answers = answers + it
        step = Step.entries[(step.ordinal + 1).coerceAtMost(Step.entries.lastIndex)]
    }
    val defaultDone = stringResource(R.string.welcome_default_yes)
    val requestDefault = rememberDefaultBrowserRequest { if (it && step == Step.DEFAULT) answer(defaultDone) }
    val scroll = rememberScrollState()
    LaunchedEffect(step, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }

    // Surface, içerik rengini (onSurface) de sağlar; koyu temada renk belirtilmeyen metinler okunur kalır.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        GlassBackdrop(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp), horizontalArrangement = Arrangement.End) {
                    if (step != Step.READY) TextButton(onClick = onDone) { Text(stringResource(R.string.welcome_skip)) }
                }
                Column(
                    Modifier.weight(1f).widthIn(max = 520.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Step.entries.filter { it <= step }.forEach { shown ->
                        Appearing(shown.name) { Said(stringResource(shown.text), first = shown == Step.HELLO) }
                        answers.getOrNull(shown.ordinal)?.let { Appearing("yanıt-$shown") { Answered(it) } }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (step) {
                        Step.HELLO -> stringResource(R.string.welcome_hello_answer).let { label -> Main(label) { answer(label) } }
                        Step.ENGINE -> Options(SearchEngine.entries.filter { it != SearchEngine.CUSTOM }.map { it to it.title }) { engine, label ->
                            settings.setSearchEngine(engine)
                            answer(label)
                        }
                        Step.LOOK -> Options(
                            listOf(
                                ThemeMode.SYSTEM to stringResource(R.string.welcome_look_system),
                                ThemeMode.LIGHT to stringResource(R.string.welcome_look_light),
                                ThemeMode.DARK to stringResource(R.string.welcome_look_dark),
                            ),
                        ) { mode, label ->
                            settings.setTheme(mode)
                            answer(label)
                        }
                        Step.DEFAULT -> {
                            val later = stringResource(R.string.welcome_default_later)
                            // Zaten varsayılansa sorulmaz.
                            LaunchedEffect(Unit) { if (isDefaultBrowser(context)) answer(defaultDone) }
                            Main(stringResource(R.string.onboarding_make_default), requestDefault)
                            Second(later) { answer(later) }
                        }
                        Step.READY -> {
                            Main(stringResource(R.string.welcome_first_search), onSearch)
                            Second(stringResource(R.string.guide_title), onGuide)
                            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.welcome_close)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Appearing(key: String, content: @Composable () -> Unit) {
    val state = remember(key) { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        state,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it / 3 },
    ) { content() }
}

/** Tarayıcının sözü: solda, uygulamanın simgesiyle. */
@Composable
private fun Said(text: String, first: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(10.dp))
        Surface(shape = RoundedCornerShape(4.dp, 22.dp, 22.dp, 22.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Text(
                text,
                style = if (first) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Kullanıcının seçimi: sağda. */
@Composable
private fun Answered(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(shape = RoundedCornerShape(22.dp, 4.dp, 22.dp, 22.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun <T> Options(options: List<Pair<T, String>>, onPick: (T, String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) -> FilledTonalButton(onClick = { onPick(value, label) }) { Text(label) } }
    }
}

@Composable
private fun Main(label: String, onClick: () -> Unit) =
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(label) }

@Composable
private fun Second(label: String, onClick: () -> Unit) =
    FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(label) }
