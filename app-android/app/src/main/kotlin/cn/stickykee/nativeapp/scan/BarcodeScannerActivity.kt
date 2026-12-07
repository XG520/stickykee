package cn.stickykee.nativeapp.scan

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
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
 * 原生条码扫描（CameraX 预览 + ML Kit bundled 识别）。
 * 由 WebView 桥 scanBarcode(req) 拉起，结果经 ScanBus 回传后由桥派发 stickykee-scan 事件。
 */
class BarcodeScannerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_REQ = "req"
    }

    private var previewView: PreviewView? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var scanner: BarcodeScanner? = null
    private val callbackFired = AtomicBoolean(false)
    private var req: String = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startCamera() else finishWithResult(false, "", "", "相机权限被拒绝")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        req = intent.getStringExtra(EXTRA_REQ) ?: ""

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        val view = PreviewView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        previewView = view
        setContentView(view)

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

    private fun startCamera() {
        val preview = previewView ?: return
        val future = ProcessCameraProvider.getInstance(applicationContext)
        val executor = ContextCompat.getMainExecutor(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider

                val barcodeScanner = BarcodeScanning.getClient()
                scanner = barcodeScanner

                val previewCase = Preview.Builder().build().also {
                    it.setSurfaceProvider(preview.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { case ->
                        case.setAnalyzer(executor) { proxy -> analyze(proxy, barcodeScanner) }
                    }

                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    previewCase,
                    analysis,
                )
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
        val cb = ScanBus.callback
        ScanBus.callback = null
        runCatching { cb?.invoke(req, ok, value, format, message) }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraProvider?.unbindAll()
        cameraProvider = null
        scanner?.close()
        scanner = null
        previewView = null
    }
}
