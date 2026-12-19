package n7.bondcast.camerax

import androidx.camera.core.CameraState
import androidx.camera.core.CameraState.StateError
import androidx.camera.core.CameraState.Type
import kotlin.test.Test
import kotlin.test.assertEquals

class CameraRevivalTest {

    @Test
    fun `работающую и открывающуюся камеру не трогаем`() {
        assertEquals(emptyList(), listOf(Type.OPEN, Type.OPENING).filter { CameraState.create(it).isDead() })
    }

    @Test
    fun `закрытую системой открываем заново`() {
        // так камера выглядит после нескольких секунд в фоне
        val disabled = StateError.create(CameraState.ERROR_CAMERA_DISABLED)
        val waiting = StateError.create(CameraState.ERROR_OTHER_RECOVERABLE_ERROR)
        val states = listOf(
            CameraState.create(Type.CLOSING, disabled),
            CameraState.create(Type.PENDING_OPEN, waiting),
            CameraState.create(Type.OPENING, waiting),
            CameraState.create(Type.CLOSED),
        )
        assertEquals(emptyList(), states.filterNot(CameraState::isDead))
    }
}
