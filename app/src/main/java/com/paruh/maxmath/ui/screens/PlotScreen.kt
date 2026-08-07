package com.paruh.maxmath.ui.screens

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.paruh.maxmath.R
import com.paruh.maxmath.engine.PlotKind
import com.paruh.maxmath.engine.PlotTask
import com.paruh.maxmath.ui.CalcUiState
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.NumberField
import com.paruh.maxmath.ui.components.OpChipRow
import com.paruh.maxmath.ui.components.ResultCard
import com.paruh.maxmath.ui.plot.EnginePlotEngine
import com.paruh.maxmath.ui.plot.GlGestureMath
import com.paruh.maxmath.ui.plot.Plot2DPainter
import com.paruh.maxmath.ui.plot.PlotGestureMath
import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.plot.PlotViewModel
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import com.paruh.maxmath.ui.plot.gl.GlViewState
import com.paruh.maxmath.ui.plot.gl.PlotGlController
import com.paruh.maxmath.ui.plot.gl.PlotGlSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PlotScreen(onBack: () -> Unit, viewModelOverride: PlotViewModel? = null) {
    val context = LocalContext.current
    val vm: PlotViewModel = viewModelOverride ?: viewModel(
        factory = viewModelFactory {
            initializer {
                PlotViewModel(
                    EnginePlotEngine(context.applicationContext),
                    context.applicationContext,
                )
            }
        },
    )
    val state by vm.state.collectAsState()

    var mode by rememberSaveable { mutableStateOf(PlotKind.PLOT_2D) }
    var functions by rememberSaveable { mutableStateOf("x^2\nsin(x)") }
    var expression3d by rememberSaveable { mutableStateOf("x^2-y^2") }
    var xMin by rememberSaveable { mutableStateOf("-5") }
    var xMax by rememberSaveable { mutableStateOf("5") }
    var yMin by rememberSaveable { mutableStateOf("-5") }
    var yMax by rememberSaveable { mutableStateOf("5") }
    var annotate by rememberSaveable { mutableStateOf(true) }
    var azimuth by rememberSaveable { mutableStateOf("60") }
    var elevation by rememberSaveable { mutableStateOf("30") }

    var imagePath by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var imgW by remember { mutableFloatStateOf(1f) }
    var imgH by remember { mutableFloatStateOf(1f) }
    var touchCoord by remember { mutableStateOf<String?>(null) }
    var live2D by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf<PlotRange?>(null) }
    var glState by remember { mutableStateOf(GlViewState()) }
    val glController = remember { PlotGlController() }

    val currentViewport by rememberUpdatedState(viewport)
    val currentScale by rememberUpdatedState(scale)
    val currentOffset by rememberUpdatedState(offset)

    LaunchedEffect(state.imagePath) {
        state.imagePath?.let {
            imagePath = it
            scale = 1f
            offset = Offset.Zero
            live2D = false
            viewport = state.range
            touchCoord = null
        }
    }
    LaunchedEffect(state.glMesh, state.glRange) {
        val mesh = state.glMesh
        val range = state.glRange
        if (mesh != null && range != null) {
            glController.setMesh(mesh, range)
            viewport = range
        }
    }

    fun regenerate() {
        val task = when (mode) {
            PlotKind.PLOT_2D -> PlotTask(
                kind = mode,
                functions = functions.lines().map { it.trim() }.filter { it.isNotBlank() },
                xMin = xMin.trim(),
                xMax = xMax.trim(),
                yMin = yMin.trim(),
                yMax = yMax.trim(),
                annotate = annotate,
            )
            PlotKind.PLOT_3D -> PlotTask(
                kind = mode,
                expression = expression3d,
                xMin = xMin.trim(),
                xMax = xMax.trim(),
                yMin = yMin.trim(),
                yMax = yMax.trim(),
                azimuth = azimuth.trim(),
                elevation = elevation.trim(),
            )
            PlotKind.CONTOUR -> PlotTask(
                kind = mode,
                expression = expression3d,
                xMin = xMin.trim(),
                xMax = xMax.trim(),
                yMin = yMin.trim(),
                yMax = yMax.trim(),
            )
        }
        scale = 1f
        offset = Offset.Zero
        live2D = false
        touchCoord = null
        glState = when (mode) {
            PlotKind.PLOT_3D -> GlViewState(
                kind = GlPlotKind.SURFACE,
                azimuthDeg = azimuth.trim().toFloatOrNull() ?: 60f,
                elevationDeg = elevation.trim().toFloatOrNull() ?: 30f,
            )
            PlotKind.CONTOUR -> GlViewState(kind = GlPlotKind.CONTOUR)
            PlotKind.PLOT_2D -> glState
        }
        glController.setState(glState)
        vm.regenerate(task)
    }

    fun saveCurrent() {
        when {
            mode == PlotKind.PLOT_2D && live2D -> {
                val asts = state.functionsAst ?: return
                val vp = currentViewport ?: return
                val bitmap = Plot2DPainter.renderToBitmap(
                    width = 1440,
                    height = 960,
                    range = vp,
                    expressions = asts,
                    annotations = state.annotations,
                    textSizePx = 24f,
                )
                saveBitmap(context, bitmap)
            }
            mode == PlotKind.PLOT_2D -> {
                val path = imagePath
                if (path != null) saveOrShare(context, path)
            }
            else -> {
                if (state.glMesh != null) {
                    glController.capture { bitmap ->
                        Handler(Looper.getMainLooper()).post { saveBitmap(context, bitmap) }
                    }
                }
            }
        }
    }

    ModuleScaffold(title = stringResource(R.string.module_plot), onBack = onBack) {
        OpChipRow(
            options = listOf(
                PlotKind.PLOT_2D to stringResource(R.string.plot_mode_2d),
                PlotKind.PLOT_3D to stringResource(R.string.plot_mode_3d),
                PlotKind.CONTOUR to stringResource(R.string.plot_mode_contour),
            ),
            selected = mode,
        ) { mode = it }

        if (mode == PlotKind.PLOT_2D) {
            OutlinedTextField(
                value = functions,
                onValueChange = { functions = it },
                label = { Text(stringResource(R.string.functions)) },
                placeholder = { Text(stringResource(R.string.functions_hint)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 5,
            )
        } else {
            OutlinedTextField(
                value = expression3d,
                onValueChange = { expression3d = it },
                label = { Text(stringResource(R.string.expression)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.xmin), xMin) { xMin = it }
            NumberField(stringResource(R.string.xmax), xMax) { xMax = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.ymin), yMin) { yMin = it }
            NumberField(stringResource(R.string.ymax), yMax) { yMax = it }
        }
        if (mode == PlotKind.PLOT_3D) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(stringResource(R.string.azimuth), azimuth) { azimuth = it }
                NumberField(stringResource(R.string.elevation), elevation) { elevation = it }
            }
        }
        if (mode == PlotKind.PLOT_2D) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.annotate), style = MaterialTheme.typography.bodySmall)
                Switch(checked = annotate, onCheckedChange = { annotate = it })
            }
        }

        Button(onClick = { regenerate() }, enabled = !state.loading) {
            Text(stringResource(R.string.regenerate))
        }
        ResultCard(
            state = CalcUiState(loading = state.loading, error = state.error),
            onCopyTex = {},
            onCopyPlain = {},
        )

        // 解码放到 IO 线程：原先在 remember 里直接 decodeFile，等于在组合
        // 线程上做一次文件读取加解码。Matplotlib 输出是 720x480，不做降采样，
        // 否则双指放大（最高 8 倍）会糊。
        val bitmapState = produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
            val path = imagePath
            value = if (path == null) {
                null
            } else {
                withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }
            }
        }
        val bitmap = bitmapState.value
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 2f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .onSizeChanged { size ->
                    imgW = size.width.toFloat().coerceAtLeast(1f)
                    imgH = size.height.toFloat().coerceAtLeast(1f)
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        when (mode) {
                            PlotKind.PLOT_2D -> {
                                scale = (scale * zoom).coerceIn(0.5f, 8f)
                                offset += pan
                                live2D = true
                            }
                            PlotKind.PLOT_3D -> {
                                glState = GlGestureMath.apply3d(glState, pan, zoom)
                                glController.setState(glState)
                            }
                            PlotKind.CONTOUR -> {
                                glState = GlGestureMath.applyContour(glState, pan, zoom, imgW, imgH)
                                glController.setState(glState)
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                        } while (event.changes.any { it.pressed })
                        if (mode == PlotKind.PLOT_2D) {
                            val base = currentViewport ?: return@awaitEachGesture
                            viewport = PlotGestureMath.transform(
                                base,
                                currentScale,
                                currentOffset,
                                imgW,
                                imgH,
                            )
                            scale = 1f
                            offset = Offset.Zero
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        if (mode == PlotKind.PLOT_2D) {
                            val vp = currentViewport ?: return@detectTapGestures
                            val x = vp.xMin + (tap.x / imgW) * (vp.xMax - vp.xMin)
                            val y = vp.yMax - (tap.y / imgH) * (vp.yMax - vp.yMin)
                            touchCoord = "(${formatNum(x)}, ${formatNum(y)})"
                        }
                    }
                },
        ) {
            when {
                mode == PlotKind.PLOT_2D && live2D && state.functionsAst != null -> {
                    val exprs = state.functionsAst!!
                    val ann = state.annotations
                    val base = currentViewport ?: state.range
                    val vp = if (base != null) {
                        PlotGestureMath.transform(base, scale, offset, imgW, imgH)
                    } else {
                        null
                    }
                    if (vp != null) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            Plot2DPainter.draw(
                                canvas = this.drawContext.canvas,
                                size = size,
                                range = vp,
                                expressions = exprs,
                                annotations = ann,
                                textSizePx = with(density) { 10.sp.toPx() },
                            )
                        }
                    }
                }
                mode == PlotKind.PLOT_2D && bitmap != null -> {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "plot",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                }
                mode != PlotKind.PLOT_2D && state.glMesh != null -> {
                    PlotGlSurface(controller = glController, modifier = Modifier.fillMaxSize())
                }
                else -> {
                    Text(
                        stringResource(R.string.functions_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            touchCoord?.let { coord ->
                Text(
                    coord,
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(4.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { saveCurrent() }) {
                Text(stringResource(R.string.save_png))
            }
            if (mode == PlotKind.PLOT_2D) {
                TextButton(onClick = { touchCoord = null }) {
                    Text(stringResource(R.string.coord_hint))
                }
            }
        }
    }
}

private fun formatNum(v: Double): String = "%.6g".format(v)

private fun saveBitmap(context: android.content.Context, bitmap: Bitmap) {
    val file = File(context.cacheDir, "plot_snapshot.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    saveOrShare(context, file.absolutePath)
}

private fun saveOrShare(context: android.content.Context, path: String) {
    val file = File(path)
    if (!file.exists()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "maxmath_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MaxMath")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            Toast.makeText(context, context.getString(R.string.saved), Toast.LENGTH_SHORT).show()
            return
        }
    }
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}
