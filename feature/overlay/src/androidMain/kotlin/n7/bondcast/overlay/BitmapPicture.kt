package n7.bondcast.overlay

import android.graphics.Bitmap

/** Холст CameraX программный, поэтому [bitmap] — в обычной памяти: `Config.HARDWARE` он не нарисует. */
public class BitmapPicture(public val bitmap: Bitmap) : OverlayPicture {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
}
