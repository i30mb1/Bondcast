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
import n7.bondcast.faces.FaceLook
import n7.bondcast.faces.FaceTarget
import n7.bondcast.faces.LookPart
import n7.bondcast.faces.usualParts
import java.io.File
import kotlin.concurrent.thread

/**
 * Без параметров — живая камера с кнопками эффектов. Остальное для замеров:
 *
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es mode bench [--es only mlkit,mp-4]
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es mode render --es clip solo --es effect vomit,fire [--ez all true]
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es mode shader --es clip solo --es look vomit [--ez all true] — шейдер по ролику
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --ez front true --ei fps 60
 * adb shell am start -S -n n7.bondcast.faces/.lab.LabActivity --es feed solo — ролик вместо камеры
 * adb shell am start -n n7.bondcast.faces/.lab.LabActivity --es play vomit [--ez all true] [--ei times 10]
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
            "shader" -> thread {
                val look = intent.getStringExtra("look")?.let(::look) ?: FaceLook.VOMIT
                ShaderRender(applicationContext).run(
                    intent.getStringExtra("clip") ?: "solo", look, target, parts(intent, look), intent.getIntExtra("fps", 24),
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
        playFrom(intent)
    }

    private fun playFrom(intent: Intent) {
        val look = intent.getStringExtra("play")?.let(::look) ?: return
        play(look, intent.getBooleanExtra("all", false), parts(intent, look), intent.getIntExtra("times", 1))
    }

    private fun look(id: String) = FaceLook.entries.firstOrNull { it.name.equals(id, ignoreCase = true) }

    /** --es parts horns,steam — из чего собрать вид. */
    private fun parts(intent: Intent, look: FaceLook): Set<LookPart> {
        val names = intent.getStringExtra("parts")?.split(',') ?: return look.usualParts
        return LookPart.entries.filter { it.look == look && it.id in names }.toSet()
    }

    private fun play(look: FaceLook, all: Boolean, parts: Set<LookPart> = look.usualParts, times: Int = 1) {
        Log.i(Bench.TAG, "эффект $look $parts все=$all")
        live?.play(look, if (all) FaceTarget.ALL else FaceTarget.MAIN, parts, times)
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
                    surface, display.rotation, feed(),
                ).also { it.start() }
                picture.postDelayed({ playFrom(intent) }, 3000)
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = false
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
    }

    private fun feed() = intent.getStringExtra("feed")?.let { clip ->
        File(getExternalFilesDir(null), "frames/$clip").listFiles().orEmpty().sortedBy { it.name }.take(FEED_FRAMES)
            // эффект ждёт первую строку снизу
            .mapNotNull { file -> BitmapFactory.decodeFile(file.path)?.let { flipped(it, it.width, it.height) } }
            .also { check(it.isNotEmpty()) { "ролик $clip не прочитался: вместо него пошла бы настоящая камера" } }
    }.orEmpty()

    private fun buttons() = HorizontalScrollView(this).apply {
        addView(
            LinearLayout(this@LabActivity).apply {
                fun button(text: String, onClick: (Button) -> Unit) = addView(
                    Button(this@LabActivity).apply { this.text = text; isAllCaps = false; setOnClickListener { onClick(this) } },
                )
                button("Только я") { isAll = !isAll; it.text = if (isAll) "Все в кадре" else "Только я" }
                button("Камера") { intent.putExtra("front", !isFront); isFront = !isFront; recreate() }
                for (look in FaceLook.entries) button(look.title) { play(look, isAll) }
                button("Злость с рогами") { play(FaceLook.RAGE, isAll, LookPart.entries.toSet()) }
            },
        )
    }

    private val FaceLook.title
        get() = when (this) {
            FaceLook.VOMIT -> "Рвота"
            FaceLook.RAINBOW -> "Радуга"
            FaceLook.HOLE -> "Чёрная дыра"
            FaceLook.GUM -> "Жвачка"
            FaceLook.MIDAS -> "Золотая маска"
            FaceLook.CRAZY -> "Безумные глаза"
            FaceLook.RAGE -> "Злость"
            FaceLook.CRY -> "Рыдания"
            FaceLook.TIPSY -> "Хмельное лицо"
        }

    private companion object {
        /** Кадр 720p в памяти — 3,5 МБ. */
        const val FEED_FRAMES = 24
    }
}
