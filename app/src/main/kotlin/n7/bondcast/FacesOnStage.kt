package n7.bondcast

import n7.bondcast.faces.FaceLook
import n7.bondcast.faces.FaceShader
import n7.bondcast.faces.FaceTarget
import n7.bondcast.memes.FaceStage

/** Эффекты на лицах для мемов: ни мемы о шейдерах, ни шейдеры о мемах не знают. */
internal fun faceStage(shader: FaceShader): FaceStage = FaceStage { meme, onStarted ->
    val look = when (meme.look) {
        "vomit" -> FaceLook.VOMIT
        "rainbow" -> FaceLook.RAINBOW
        // панель новее приложения
        else -> throw IllegalArgumentException("вид «${meme.look}» ещё не умеем")
    }
    shader.play(look, if (meme.everyone) FaceTarget.ALL else FaceTarget.MAIN, onStarted)
}
