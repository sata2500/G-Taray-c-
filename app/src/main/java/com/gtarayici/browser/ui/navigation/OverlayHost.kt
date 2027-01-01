package com.gtarayici.browser.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * Tam ekran sayfaları (ayarlar, geçmiş, sekmeler…) tek yerden, animasyonlu açıp kapatan katman.
 *
 * - Açılış, sayfanın açıldığı yerden gelir ([PageMotion]): yandan, alttaki çubuktan ya da dokunulan düğmeden; kapanış
 *   aynı yolu geri izler. Katmanın boyutu canlandırılmaz (yoksa her sayfa sol üst köşeden büyüyerek geliyordu). Süreler ve yaylar Material 3 Expressive hareket
 *   şemasından gelir (bkz. docs/DESIGN.md).
 * - Android 14+ öngörülü geri hareketi: sayfa parmakla birlikte küçülür ve kenara kayar; bırakılınca kapanır,
 *   vazgeçilince yaylanarak yerine döner. Sayfaların kendi iç geri işleyicileri (alt sayfa, klasör) önceliklidir.
 * - Her sayfa bir Surface içinde çizilir: renk verilmeyen metinler de doğru içerik rengini alır.
 *
 * [none] hiçbir sayfanın açık olmadığı durumdur; [fullBleed] true dönen sayfalar (ör. kamera) sistem çubuklarının
 * altına kadar ve zeminsiz çizilir.
 */
@Composable
fun <T> OverlayHost(
    current: T,
    none: T,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Altta bekleyen sayfalar: geri gelinince kaydırma konumu, açık alt sayfa gibi durumları korunur. */
    retained: List<T> = emptyList(),
    fullBleed: (T) -> Boolean = { false },
    /** true dönen sayfalar renkli cam zeminde durur; zemin durum ve gezinme çubuğunun arkasına da uzanır. */
    backdrop: (T) -> Boolean = { false },
    /** Sayfanın nereden açıldığı (bkz. [PageMotion]). */
    motion: (T) -> PageMotion = { PageMotion.Side },
    content: @Composable (T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var edge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val settle = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    // Kapanan sayfanın durumu silinir; yeniden açılınca baştan başlar.
    val states = rememberSaveableStateHolder()
    val known = remember { mutableSetOf<Any>() }
    LaunchedEffect(current, retained) {
        val alive = retained.map { it as Any } + (current as Any)
        known.filter { it !in alive }.forEach { states.removeState(it); known -= it }
        known += current as Any
    }

    // Yeni bir sayfa açıldığında önceki hareketten kalan dönüşüm sıfırlanır.
    LaunchedEffect(current) { progress.snapTo(0f) }

    PredictiveBackHandler(enabled = current != none) { events ->
        try {
            events.collect { event ->
                edge = event.swipeEdge
                progress.snapTo(event.progress)
            }
            onBack()
        } catch (e: CancellationException) {
            scope.launch { progress.animateTo(0f, settle) }
            throw e
        }
    }

    val offsetSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastFade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val shift = with(LocalDensity.current) { 48.dp.roundToPx() }
    // Tam ekran büyüme zıplamadan biter: taşan sayfanın kenarları ekranın dışına çıkmasın.
    val growSpec = spring<Float>(dampingRatio = 0.95f, stiffness = 420f)

    AnimatedContent(
        targetState = current,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            if (targetState == none) {
                // Kapanış: sayfa geldiği yere döner, altındaki tarayıcı zaten yerinde.
                ContentTransform(
                    targetContentEnter = EnterTransition.None,
                    initialContentExit = when (val from = motion(initialState)) {
                        PageMotion.Side -> slideOutHorizontally(offsetSpec) { shift } + fadeOut(fastFade)
                        PageMotion.Rise -> slideOutVertically(offsetSpec) { shift } + fadeOut(fastFade)
                        is PageMotion.Grow ->
                            scaleOut(growSpec, targetScale = if (from.into) 1.5f else 0.35f, transformOrigin = from.exit) +
                                fadeOut(tween(if (from.into) 170 else 200))
                    },
                    targetContentZIndex = 0f,
                    sizeTransform = null,
                )
            } else {
                ContentTransform(
                    targetContentEnter = when (val from = if (initialState == none) motion(targetState) else PageMotion.Side) {
                        PageMotion.Side -> slideInHorizontally(offsetSpec) { shift } + fadeIn(fadeSpec)
                        PageMotion.Rise -> slideInVertically(offsetSpec) { shift } + fadeIn(fadeSpec)
                        is PageMotion.Grow ->
                            scaleIn(growSpec, initialScale = 0.35f, transformOrigin = from.enter) + fadeIn(tween(160))
                    },
                    initialContentExit = fadeOut(fastFade),
                    targetContentZIndex = 1f,
                    sizeTransform = null,
                )
            }
        },
        label = "tam ekran sayfa",
    ) { page ->
        if (page == none) return@AnimatedContent
        states.ForgetWhenGone(page as Any) { page == current || page in retained }
        val p = progress.value
        val dragged = Modifier.graphicsLayer {
            val scale = 1f - 0.08f * p
            scaleX = scale
            scaleY = scale
            translationX = (if (edge == BackEventCompat.EDGE_RIGHT) -1f else 1f) * p * 32.dp.toPx()
            shape = RoundedCornerShape(28.dp * p)
            clip = p > 0f
            // Hareket sürerken sayfa bir kez çizilip resim olarak taşınır; her karede bütün kartlar yeniden çizilmez.
            compositingStrategy = if (p > 0f || transition.isRunning) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
        if (fullBleed(page)) {
            Box(Modifier.fillMaxSize().then(dragged)) { states.SaveableStateProvider(page as Any) { content(page) } }
        } else if (backdrop(page)) {
            com.gtarayici.browser.ui.designsystem.GlassBackdrop(Modifier.fillMaxSize().then(dragged)) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    com.gtarayici.browser.ui.designsystem.LocalBackdropBehind provides true,
                ) {
                    Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                        states.SaveableStateProvider(page as Any) { content(page) }
                    }
                }
            }
        } else {
            Surface(Modifier.fillMaxSize().then(dragged), color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                    states.SaveableStateProvider(page as Any) { content(page) }
                }
            }
        }
    }
}

/**
 * Kapanan sayfanın durumunu, sayfa ekrandan tümüyle kalkınca siler; [SaveableStateHolder.SaveableStateProvider]'dan önce
 * çağrılır. Yalnız kapanırken silmek yetmiyordu: uygulama arka plana geçtiğinde alınan kopya kalıyor, sayfa yeniden
 * açılınca eski yerinden sürüyordu.
 */
@Composable
internal fun SaveableStateHolder.ForgetWhenGone(key: Any, stillOpen: () -> Boolean) {
    val open by rememberUpdatedState(stillOpen)
    DisposableEffect(key) { onDispose { if (!open()) removeState(key) } }
}
