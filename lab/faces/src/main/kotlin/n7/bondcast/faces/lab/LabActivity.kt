package n7.bondcast.faces.lab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.TextureView
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import n7.bondcast.faces.FaceEffects
import n7.bondcast.faces.FaceTarget
import java.io.File
import kotlin.concurrent.thread

/**
 * Без параметров — живая камера с кнопками эффектов. Остальное для замеров:
 *
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es mode bench [--es only mlkit,mp-4]
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es mode render --es clip solo --es effect vomit,fire [--ez all true]
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --ez front true --ei fps 60 --ez analysis false
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es feed solo — модель смотрит ролик вместо камеры
 * adb shell am start -n n7.bondcast.faces/.lab.LabActivity --es play vomit [--ez all true]
 */
internal class LabActivity : ComponentActivity() {

    private var live: Live? = null
    private var isAll = false
    private var isFront = true
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recreate() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val effects = intent.getStringExtra("effect")?.split(',') ?: FaceEffects.all.map { it.id }
        val target = if (intent.getBooleanExtra("all", false)) FaceTarget.ALL else FaceTarget.MAIN
        when (intent.getStringExtra("mode")) {
            "bench" -> thread { Bench(applicationContext).run(intent.getStringExtra("only")) }
            "render" -> thread {
                Render(applicationContext).run(
                    intent.getStringExtra("clip") ?: "solo", effects, target, intent.getIntExtra("fps", 24),
                    intent.getBooleanExtra("save", true),
                )
            }
            else -> showCamera(savedInstanceState?.getBoolean("front") ?: intent.getBooleanExtra("front", true))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("front", isFront)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("play")?.let { play(it, intent.getBooleanExtra("all", false)) }
        if (intent.hasExtra("points")) live?.toggleBox()
    }

    private fun play(id: String, all: Boolean) {
        val effect = FaceEffects.byId(id) ?: return
        Log.i(Bench.TAG, "эффект $id все=$all")
        live?.play(effect, if (all) FaceTarget.ALL else FaceTarget.MAIN)
    }

    private fun showCamera(front: Boolean) {
        isFront = front
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.CAMERA)
            return
        }
        val picture = TextureView(this)
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(picture, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
            addView(buttons(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        // кадр целиком, без обрезки: 16:9 или 9:16, как повёрнут экран
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l - root.paddingLeft - root.paddingRight
            val h = b - t - root.paddingTop - root.paddingBottom
            val aspect = if (w > h) 16f / 9 else 9f / 16
            val fitted = minOf(w, (h * aspect).toInt())
            val params = picture.layoutParams
            if (params.width != fitted) picture.post {
                picture.layoutParams = params.apply { width = fitted; height = (fitted / aspect).toInt() }
            }
        }
        setContentView(root)
        picture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (live != null) return
                live = Live(
                    this@LabActivity, this@LabActivity, front, intent.getIntExtra("fps", 30),
                    intent.getBooleanExtra("analysis", true), surface, display.rotation, feed(),
                ).also { it.start() }
                intent.getStringExtra("play")?.let { id -> picture.postDelayed({ play(id, intent.getBooleanExtra("all", false)) }, 3000) }
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = false
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
    }

    private fun feed() = intent.getStringExtra("feed")?.let { clip ->
        File(getExternalFilesDir(null), "frames/$clip").listFiles().orEmpty().sortedBy { it.name }.take(FEED_FRAMES)
            .mapNotNull { BitmapFactory.decodeFile(it.path) }
    }.orEmpty()

    private fun buttons() = HorizontalScrollView(this).apply {
        addView(
            LinearLayout(this@LabActivity).apply {
                fun button(text: String, onClick: (Button) -> Unit) = addView(
                    Button(this@LabActivity).apply { this.text = text; isAllCaps = false; setOnClickListener { onClick(this) } },
                )
                button("Только я") { isAll = !isAll; it.text = if (isAll) "Все в кадре" else "Только я" }
                button("Камера") { intent.putExtra("front", !isFront); isFront = !isFront; recreate() }
                for (effect in FaceEffects.all) button(effect.title) { play(effect.id, isAll) }
                button("Точки") { live?.toggleBox() }
            },
        )
    }

    private companion object {
        /** Кадр 720p в памяти — 3,5 МБ. */
        const val FEED_FRAMES = 24
    }
}
