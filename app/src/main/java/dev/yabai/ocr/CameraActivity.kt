package dev.yabai.ocr

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import dev.yabai.ocr.capture.CameraControls
import dev.yabai.ocr.capture.CameraPhoto
import dev.yabai.ocr.capture.DeviceRotation
import dev.yabai.ocr.capture.placeInPhoneFrame
import dev.yabai.ocr.capture.PhotoWait
import dev.yabai.ocr.capture.ScreenMetrics
import dev.yabai.ocr.overlay.loadingBar
import dev.yabai.ocr.overlay.roundedBackground
import dev.yabai.ocr.service.FloatingOcrService
import dev.yabai.ocr.util.dp
import java.io.File

/**
 * The bubble's camera (R46d, R48a): a screen of its own, not a doorway to the camera app.
 *
 * The system camera app puts «✕ / ✓» between the shot and the reading, and answering ✓ closed this
 * screen and opened another one with the photo. The shutter is the decision here: the preview is
 * replaced by the picture that was just taken — the very picture the picker will draw its boxes over
 * — and a spinner sits on it while the engines work. Nothing is asked and nothing is opened.
 *
 * The picture goes to a file in the app's cache, because that is what the engines read; the service
 * decodes it and deletes it, so nothing is ever added to the gallery. This screen stays until the
 * service says the reading is on screen ([FloatingOcrService.ACTION_PHOTO_READY]) and only then
 * steps out of the way — the picker's page is the same photo, so the change is invisible.
 */
class CameraActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var frozenPhoto: ImageView
    private lateinit var loading: View

    /** The phone's frame the wait sits in, so «Reconhecendo…» is at the top of the picture (R79). */
    private lateinit var loadingFrame: FrameLayout
    private lateinit var shutter: View
    private lateinit var close: View

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var imageCapture: ImageCapture? = null

    /** The file the camera wrote, until the service takes it over. */
    private var photo: File? = null

    /** True from the shutter press until the reading is on screen; a second press does nothing. */
    private var waitingForReading = false

    /** Whether the service already owns [photo]; it deletes the file, so this screen must not. */
    private var handedOff = false

    private var reading: BroadcastReceiver? = null

    /** The system bars of the window, as margin for the controls pinned to those edges (R48p). */
    private var bars: Insets = Insets.NONE

    /**
     * The turn the picture is written in, from the phone's own orientation (R48f).
     *
     * The display is not the phone: with the rotation locked, or one that has not been applied yet,
     * it says upright while the phone is sideways.
     */
    private var targetRotation: Int = Surface.ROTATION_0

    /**
     * The turn the page of this shot takes, read at the shutter (R48g).
     *
     * Not read when the file is handed over: the phone can still be turned while the picture is
     * being written, and the page belongs to the frame the photograph was aimed in.
     */
    private var photoPageTurn = 0

    /**
     * Whether the camera is already running (R48j): a leave only closes the screen with it up.
     */
    private var cameraRunning = false

    /** Keeps the preview and [targetRotation] following the phone while this screen is up (R48d). */
    private var rotationListener: OrientationEventListener? = null

    /**
     * The wait for the service to say the reading is on screen (R48c).
     *
     * Its answer is what closes this screen; without a limit, a service that died or a notice that
     * was lost would leave the frozen photo and the spinner up for good.
     */
    private val wait = PhotoWait(onTimeout = { photoWaitExpired() })

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else denyCamera()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The picture belongs to the camera session of this screen, and the service it hands it to
        // is the one that opened it.
        if (savedInstanceState != null || !FloatingOcrService.isRunning) {
            finish()
            return
        }
        buildScreen()
        listenForReading()
        listenForRotation()
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    // --- screen --------------------------------------------------------------------------------

    private fun buildScreen() {
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        // Drawn behind the bars: the page the picker shows is the whole screen, fitted and centred,
        // so the frozen photo has to be laid out the same way for the handover to be invisible.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        previewView = PreviewView(this).apply {
            // The whole frame, letterboxed, so the preview already has the size of the photo (R48e).
            scaleType = PreviewView.ScaleType.FIT_CENTER
            // A TextureView, not a SurfaceView: the preview is turned by the phone's orientation and
            // a surface view can only follow the display's, which is what the rotation leaves behind
            // when the display does not turn (R48f).
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        frozenPhoto = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        loading = buildLoading()
        loadingFrame = FrameLayout(this).apply {
            addView(
                loading,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ).apply { topMargin = dp(LOADING_TOP) },
            )
        }
        shutter = buildShutter()
        close = buildClose()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(previewView, matchParent())
        root.addView(frozenPhoto, matchParent())
        // The wait gets a frame of its own, laid out like the picture: at the top of the phone's
        // frame instead of over the middle of the window, and no wider than the phone (R79). The
        // frame stays up while the bar inside it is hidden, so showing the wait is still the one
        // `loading.visibility` the cancel and the handoff use (R48m).
        root.addView(loadingFrame, matchParent())
        // Targets, not content: they keep their place on the phone (R48p).
        root.addView(close, FrameLayout.LayoutParams(dp(44), dp(44)))
        root.addView(shutter, FrameLayout.LayoutParams(dp(76), dp(76)))
        setContentView(root)
        applyPhotoFrame()
        applyControlFrame()
        applyBarInsets(root)
    }

    /** Keeps the controls off the system bars, which this screen draws behind (R48p). */
    private fun applyBarInsets(root: FrameLayout) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            applyControlFrame()
            insets
        }
    }

    /** Pins the shutter to the phone's bottom edge and the ✕ to its top-right corner (R48p). */
    internal fun applyControlFrame(rotation: Int = displayRotation()) {
        val placement = CameraControls.placement(rotation)
        placeControl(shutter, dp(76), dp(28), placement.shutterGravity, placement.shutterSide)
        placeControl(
            close,
            dp(44),
            dp(16),
            placement.closeGravity,
            placement.closeVertical,
            placement.closeHorizontal,
        )
    }

    /** One control, sized and pinned to the [sides] of the window that show the phone's edges. */
    private fun placeControl(
        view: View,
        size: Int,
        baseMargin: Int,
        gravity: Int,
        vararg sides: CameraControls.Side,
    ) {
        val params = FrameLayout.LayoutParams(size, size, gravity)
        for (side in sides) {
            when (side) {
                CameraControls.Side.TOP -> params.topMargin = baseMargin + bars.top
                CameraControls.Side.BOTTOM -> params.bottomMargin = baseMargin + bars.bottom
                CameraControls.Side.START -> params.leftMargin = baseMargin + bars.left
                CameraControls.Side.END -> params.rightMargin = baseMargin + bars.right
            }
        }
        view.layoutParams = params
    }

    /** The display's turn from the phone's natural frame: 0 when the screen did not turn (R48p). */
    private fun displayRotation(): Int {
        @Suppress("DEPRECATION")
        val display = getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        return display?.rotation ?: Surface.ROTATION_0
    }

    /**
     * The picture stays put while the engines read it; this is the only thing that moves.
     *
     * The wait is the panel's own thin bar ([loadingBar], R57): the camera had a card, a wording and
     * a layout of its own, and «Reconhecendo o texto…» came out cut in it (R50). One builder for the
     * two means the wait cannot look different depending on whether the picture came from the bubble
     * or the camera.
     */
    private fun buildLoading(): View = loadingBar(
        label = getString(R.string.recognizing),
        textColor = Color.WHITE,
        onCancel = { cancelReading() },
        background = roundedBackground(0xCC1B1D24.toInt(), dp(16).toFloat(), 0x33FFFFFF),
    ).apply {
        visibility = View.GONE
        tag = LOADING_TAG
    }

    private fun buildShutter(): View = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(4), 0x66FFFFFF)
        }
        isClickable = true
        isFocusable = true
        isEnabled = false
        contentDescription = getString(R.string.camera_shutter)
        setOnClickListener { shoot() }
    }

    /**
     * The way out of the camera: a red cross, bare on the dark preview.
     *
     * Drawn as a label, not as an [ImageView] of `ic_menu_stop`: the vector carries its own
     * transparent margin around the cross (the ink spans 6..18 of a 24 dp viewport), so the icon
     * read as a small, slightly shy cross. There is no circle behind it any more — the cross was
     * never quite in the middle of one — so nothing is left to misalign: the view centres the glyph
     * itself, and the cross is the button.
     */
    private fun buildClose(): View = TextView(this).apply {
        text = "✕"
        setTextColor(getColor(R.color.warn))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = getString(R.string.camera_close)
        isClickable = true
        isFocusable = true
        setOnClickListener { finish() }
    }

    /**
     * Lays the preview and the photo out in the phone's frame (R48h).
     *
     * Only the layout changes: the preview stream and the bitmap are the same, drawn whole and
     * fitted. CameraX already renders the preview with the phone's rotation (R48f), so turning the
     * view is enough for the preview, the frozen photo and the picker's page to be one rectangle, and
     * for the handovers between them to be invisible.
     */
    internal fun applyPhotoFrame(turn: Int = pageTurn()) {
        // The whole display — the same measurement the picker's page uses (R48j).
        val screen = ScreenMetrics.real(this)
        placeInPhoneFrame(
            listOf(previewView, frozenPhoto, loadingFrame),
            screen.widthPixels,
            screen.heightPixels,
            turn,
        )
        // The wait is content, like the picture: in that frame, turned with it (R48l), and as wide
        // as the phone's short side, so it is the same bar upright or sideways (R79). Sized to the
        // window instead, it took the window's long side with the phone on its side — a strip
        // across the whole screen, with «Cancelar» under the shutter.
        val bar = loading.layoutParams as FrameLayout.LayoutParams
        bar.width = minOf(screen.widthPixels, screen.heightPixels) - dp(2 * 16)
        loading.layoutParams = bar
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT,
    )

    // --- camera --------------------------------------------------------------------------------

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull()
            if (provider == null) {
                cameraFailed()
                return@addListener
            }
            cameraProvider = provider
            val preview = Preview.Builder()
                .setTargetRotation(targetRotation)
                .build()
                .apply { setSurfaceProvider(previewView.surfaceProvider) }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetRotation(targetRotation)
                .build()
            // A camera that cannot be opened (in use, removed, disabled) closes the screen, not the
            // app: the bubble is still there behind it.
            val bound = runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            }
            if (bound.isFailure) {
                cameraFailed()
                return@addListener
            }
            imageCapture = capture
            previewUseCase = preview
            // Only now is there a camera to leave: from here a home press closes the picture (R48j).
            cameraRunning = true
            shutter.isEnabled = true
        }, ContextCompat.getMainExecutor(this))
    }

    private fun shoot() {
        val capture = imageCapture ?: return
        if (waitingForReading) return
        // Applied again here, so the file cannot be written in a rotation the phone has already left
        // behind: the use case keeps the last value it was given (R48f).
        capture.targetRotation = targetRotation
        photoPageTurn = pageTurn()
        // The app's own cache, never the gallery: the service reads the file and deletes it, and a
        // shot that never got read is swept here before the next one.
        val directory = File(cacheDir, "photos").apply { mkdirs() }
        CameraPhoto.clearLeftovers(directory)
        val file = runCatching { File.createTempFile("photo-", ".jpg", directory) }.getOrNull()
        if (file == null) {
            cameraFailed()
            return
        }
        photo = file
        waitingForReading = true
        shutter.isEnabled = false
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    freezeAndHand(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    // A failed shot leaves the camera where it is: the next press tries again.
                    waitingForReading = false
                    shutter.isEnabled = true
                    file.delete()
                    Toast.makeText(this@CameraActivity, R.string.capture_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    /**
     * The photo becomes the screen while the engines read it (R48a).
     *
     * The camera is released and the picture that was just taken is drawn where the preview was, so
     * the shutter itself is the «keep this photo» answer — there is no second step to give. The photo
     * is decoded before the handoff, because the service deletes the file as it reads it.
     */
    private fun freezeAndHand(file: File) {
        cameraProvider?.unbindAll()
        // No camera to leave until it is opened again, so the home button keeps the picture (R48j).
        cameraRunning = false
        previewView.visibility = View.GONE
        loading.visibility = View.VISIBLE
        val maxSide = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        Thread({
            val shown = CameraPhoto.preview(file, maxSide)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (shown != null) {
                    frozenPhoto.setImageBitmap(shown)
                    frozenPhoto.visibility = View.VISIBLE
                }
                hand(file)
            }
        }, "photo-preview").start()
    }

    /** From here the file belongs to the service, which reads it and deletes it. */
    private fun hand(file: File) {
        handedOff = true
        val intent = Intent(this, FloatingOcrService::class.java).apply {
            action = FloatingOcrService.ACTION_PHOTO
            putExtra(FloatingOcrService.EXTRA_PHOTO_PATH, file.path)
            // How the picker has to lay the page out so it follows the phone rather than the window
            // (R48g) — the frame this picture was taken in.
            putExtra(FloatingOcrService.EXTRA_PHOTO_TURN, photoPageTurn)
        }
        if (runCatching { startService(intent) }.isFailure) {
            handedOff = false
            file.delete()
            cameraFailed()
            return
        }
        // The answer closes this screen; the wait is what closes it when the answer never comes.
        wait.arm()
    }

    /**
     * The service never said the reading was on screen (R48c).
     *
     * Nothing is thrown away: the frozen photo gives the screen back to the preview and the shutter
     * is armed again, so the user can take another picture or leave with the ✕. A reading that shows
     * up late anyway is not a broken one — the picker opens over whatever is on screen by then.
     */
    private fun photoWaitExpired() {
        if (!waitingForReading) return
        resetShot()
        Toast.makeText(this, R.string.camera_no_answer, Toast.LENGTH_LONG).show()
    }

    /**
     * «Cancelar»: the reading is abandoned and the camera is ready for another shot (R48m).
     *
     * From the handoff the service owns the read, so it is the one told to stop; a file it never
     * decoded is swept with the next shot (`CameraPhoto.clearLeftovers`).
     */
    private fun cancelReading() {
        if (!waitingForReading) return
        if (handedOff) {
            val intent = Intent(this, FloatingOcrService::class.java)
                .setAction(FloatingOcrService.ACTION_CANCEL_READ)
            runCatching { startService(intent) }
        }
        resetShot()
    }

    /** The picture gives the screen back to the preview, with the shutter armed again. */
    private fun resetShot() {
        waitingForReading = false
        loading.visibility = View.GONE
        frozenPhoto.visibility = View.GONE
        frozenPhoto.setImageDrawable(null)
        previewView.visibility = View.VISIBLE
        shutter.isEnabled = true
        startCamera()
    }

    /**
     * Follows the phone while this screen is open (R48d, R48f).
     *
     * The rotation comes from how the phone is held, not from the display. A display that does not
     * rotate — the user turned the phone with «giro automático» off, or the new turn had not landed
     * yet — left `ImageCapture` with `ROTATION_0` while the page was sideways: CameraX wrote the
     * picture in that turn, [CameraPhoto] read it back the same way, and the engines were handed a
     * page on its side, where they pick up glyph fragments instead of text columns and every box
     * lands over the wrong piece. The preview gets the same rotation, so the picture frozen over it
     * at the shutter is the frame the user aimed at.
     */
    private fun listenForRotation() {
        if (rotationListener != null) return
        val listener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                // Lying flat: the sensor has no answer, and ROTATION_0 would be a guess.
                if (orientation == DeviceRotation.UNKNOWN) return
                val rotation = DeviceRotation.surfaceRotation(orientation)
                if (rotation == targetRotation) return
                targetRotation = rotation
                previewUseCase?.targetRotation = rotation
                applyPhotoFrame()
                applyControlFrame()
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        rotationListener = listener
    }

    /**
     * The turn the picker's page takes so the picture follows the phone (R48g).
     *
     * The page takes the photo's frame. When the screen did not turn with the phone — «giro
     * automático» off, or a turn that has not landed yet — that frame is sideways to the window, and
     * the picker turns the page into it: a landscape window means the screen did turn, so no turn.
     */
    private fun pageTurn(): Int = DeviceRotation.pageTurn(
        targetRotation,
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT,
    )

    /**
     * Waits for the service to put the reading on screen.
     *
     * It is what lets this screen go without a hole appearing: the picker draws the same photo as
     * its page, so by the time it is up there is nothing of the camera left to see.
     */
    private fun listenForReading() {
        if (reading != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != FloatingOcrService.ACTION_PHOTO_READY) return
                wait.settle()
                finish()
            }
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(FloatingOcrService.ACTION_PHOTO_READY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        reading = receiver
    }

    /**
     * The home screen or the list of apps takes the user away from the picture (R48i).
     *
     * A photo belongs to this screen: the file lives in the app's cache and the reading belongs to
     * the panel behind the bubble, so the camera does not wait in the background — which is what the
     * app already does when the picker or a panel loses the screen. The file the service never took
     * is deleted on the way out ([onDestroy]).
     *
     * Only once the camera is running: the system announces the same leave when the camera
     * permission dialog is put up, and there is no camera to take away then (R48j).
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (cameraRunning) finish()
    }

    private fun denyCamera() {
        Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun cameraFailed() {
        Toast.makeText(this, R.string.capture_failed, Toast.LENGTH_SHORT).show()
        finish()
    }

    /**
     * The window turned with the phone (R48l): the picture takes the new window's size.
     *
     * The frame is laid out from the display's measurement, so a window that turns while this screen
     * is up would keep the frame it had — a portrait rectangle in a landscape window, a band down the
     * middle of the screen. Laid out again here, the picture is the whole screen in either position.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPhotoFrame()
        applyControlFrame()
    }

    override fun onDestroy() {
        wait.settle()
        reading?.let { runCatching { unregisterReceiver(it) } }
        reading = null
        runCatching { rotationListener?.disable() }
        rotationListener = null
        runCatching { cameraProvider?.unbindAll() }
        // Until the service has the file it is this screen's to delete; after that the service
        // deletes it, and doing it here could pull it from under the read.
        if (!handedOff) photo?.delete()
        super.onDestroy()
    }

    companion object {
        /** Tag on the loading card, so a layout test can find it without walking the tree. */
        const val LOADING_TAG = "yabai.cameraLoading"

        /** How far below the frame's top the wait sits: clear of the ✕, at the top of the photo. */
        const val LOADING_TOP = 72
    }
}
