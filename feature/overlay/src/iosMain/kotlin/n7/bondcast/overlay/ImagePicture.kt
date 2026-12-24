package n7.bondcast.overlay

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.UIKit.UIImage
import kotlin.math.roundToInt

@OptIn(ExperimentalForeignApi::class)
public class ImagePicture(public val image: UIImage) : OverlayPicture {
    override val width: Int = image.size.useContents { (width * image.scale).roundToInt() }
    override val height: Int = image.size.useContents { (height * image.scale).roundToInt() }
}
