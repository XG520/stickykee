package cn.stickykee.nativeapp.scan

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

/** 扫码结果回调：Activity 退出前只会回调一次，回调后自动置空。 */
object ScanBus {
    var callback: ((req: String, ok: Boolean, value: String, format: String, message: String) -> Unit)? = null
}

/**
 * 原生条码扫描：CameraX 预览 + ML Kit bundled 识别，UI 为微信「扫一扫」风格
 * （半透明遮罩 + 四角取景框 + 扫描线 + 手电筒 / 相册）。
 * 由原生页面或 WebView 桥拉起，结果经 ScanBus 回传。
 */
class BarcodeScannerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_REQ = "req"
    }

    private var previewView: PreviewView? = null
    private var overlay: ScannerOverlayView? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraControl: CameraControl? = null
    private var scanner: BarcodeScanner? = null
    private var torchButton: TextView? = null
    private var torchOn = false
    private val callbackFired = AtomicBoolean(false)
    private var req: String = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startCamera() else finishWithResult(false, "", "", "相机权限被拒绝")
    }

    /** 相册选图识别：与实时预览共用同一套 ScanBus 回传。 */
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val activeScanner = scanner
        if (activeScanner == null) {
            Toast.makeText(this, "相机尚未就绪", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        runCatching { InputImage.fromFilePath(this, uri) }
            .onSuccess { image ->
                activeScanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        val hit = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }
                        if (hit == null) {
                            Toast.makeText(this, "图片中未识别到条码", Toast.LENGTH_SHORT).show()
                        } else {
                            finishWithResult(true, hit.rawValue.orEmpty(), formatName(hit.format), "")
                        }
                    }
                    .addOnFailureListener {
                        Toast.makeText(this, "识别失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                    }
            }
            .onFailure { Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        req = intent.getStringExtra(EXTRA_REQ) ?: ""
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.BLACK) })

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            setBackgroundColor(Color.BLACK)
        }
        previewView = preview
        root.addView(preview, matchParams())

        val scanOverlay = ScannerOverlayView(this)
        overlay = scanOverlay
        root.addView(scanOverlay, matchParams())

        // 顶部：返回 + 标题（微信扫一扫）
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(48, 120, 48, 24)
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 38f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 36, 0)
            setOnClickListener { finishWithResult(false, "", "", "已取消") }
        }
        val title = TextView(this).apply {
            text = "扫一扫"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        topBar.addView(back)
        topBar.addView(title)
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ),
        )

        // 底部：提示 + 相册 / 手电筒
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 24, 48, 150)
        }
        bottom.addView(
            TextView(this).apply {
                text = "将二维码 / 条形码放入框内，即可自动扫描"
                textSize = 14f
                setTextColor(Color.parseColor("#E6FFFFFF"))
            },
        )
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 36, 0, 0)
        }
        val album = pillButton("相册") { imagePicker.launch("image/*") }
        torchButton = pillButton("手电筒") { toggleTorch() }
        actions.addView(album)
        actions.addView(TextView(this).apply { text = "    " })
        actions.addView(torchButton)
        bottom.addView(actions)
        root.addView(
            bottom,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )

        setContentView(root)
        scanOverlay.startScanning()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finishWithResult(false, "", "", "已取消")
        })

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun matchParams() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )

    /** 半透明黑底 + 白色描边的胶囊按钮（与微信扫码底部操作一致）。 */
    private fun pillButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(48, 22, 48, 22)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#33000000"))
            setStroke(2, Color.parseColor("#88FFFFFF"))
            cornerRadius = 999f
        }
        setOnClickListener { onClick() }
    }

    private fun toggleTorch() {
        val control = cameraControl
        if (control == null) {
            Toast.makeText(this, "相机尚未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        val future = control.enableTorch(!torchOn)
        future.addListener({
            runCatching { future.get() }
                .onSuccess {
                    torchOn = !torchOn
                    torchButton?.text = if (torchOn) "关闭手电筒" else "手电筒"
                }
                .onFailure { Toast.makeText(this, "手电筒不可用", Toast.LENGTH_SHORT).show() }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startCamera() {
        val previewView = previewView ?: return
        val future = ProcessCameraProvider.getInstance(applicationContext)
        val executor = ContextCompat.getMainExecutor(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider

                val barcodeScanner = BarcodeScanning.getClient()
                scanner = barcodeScanner

                val previewCase = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { case ->
                        case.setAnalyzer(executor) { proxy -> analyze(proxy, barcodeScanner) }
                    }

                val camera = provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    previewCase,
                    analysis,
                )
                cameraControl = camera.cameraControl
            } catch (e: Exception) {
                finishWithResult(false, "", "", "相机启动失败")
            }
        }, executor)
    }

    private fun analyze(proxy: ImageProxy, barcodeScanner: BarcodeScanner) {
        try {
            val mediaImage = proxy.image ?: return
            val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
            barcodeScanner.process(input)
                .addOnSuccessListener { barcodes ->
                    val hit = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() } ?: return@addOnSuccessListener
                    finishWithResult(true, hit.rawValue.orEmpty(), formatName(hit.format), "")
                }
                .addOnFailureListener { /* 识别失败静默继续 */ }
        } finally {
            proxy.close()
        }
    }

    private fun formatName(format: Int): String = when (format) {
        Barcode.FORMAT_QR_CODE -> "QR_CODE"
        Barcode.FORMAT_EAN_13 -> "EAN_13"
        Barcode.FORMAT_EAN_8 -> "EAN_8"
        Barcode.FORMAT_CODE_128 -> "CODE_128"
        Barcode.FORMAT_CODE_39 -> "CODE_39"
        Barcode.FORMAT_CODE_93 -> "CODE_93"
        Barcode.FORMAT_CODABAR -> "CODABAR"
        Barcode.FORMAT_ITF -> "ITF"
        Barcode.FORMAT_UPC_A -> "UPC_A"
        Barcode.FORMAT_UPC_E -> "UPC_E"
        Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
        Barcode.FORMAT_PDF417 -> "PDF417"
        Barcode.FORMAT_AZTEC -> "AZTEC"
        else -> "UNKNOWN"
    }

    /** 结束并回传（原子标记，重复调用无副作用）。 */
    private fun finishWithResult(ok: Boolean, value: String, format: String, message: String) {
        if (!callbackFired.compareAndSet(false, true)) return
        overlay?.stopScanning()
        val cb = ScanBus.callback
        ScanBus.callback = null
        runCatching { cb?.invoke(req, ok, value, format, message) }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        overlay?.stopScanning()
        cameraProvider?.unbindAll()
        cameraProvider = null
        cameraControl = null
        scanner?.close()
        scanner = null
        previewView = null
        overlay = null
    }
}
