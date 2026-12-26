package n7.bondcast

import n7.bondcast.faces.FacePlayer
import n7.bondcast.faces.play
import n7.bondcast.memes.FaceStage

/** Эффекты на лицах для мемов: ни мемы о шейдерах, ни шейдеры о мемах не знают. */
internal fun faceStage(faces: FacePlayer): FaceStage = FaceStage { meme, onStarted -> faces.play(meme.look, meme.everyone, meme.parts, onStarted) }
