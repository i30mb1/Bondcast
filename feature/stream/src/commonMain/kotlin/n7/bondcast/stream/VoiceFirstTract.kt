package n7.bondcast.stream

import n7.srtla.abr.Sparing

/** Движок, который умеет беречь голос на очень слабой сети: тонкий звук и замершая картинка, см. [Sparing]. */
public fun interface VoiceFirstTract {

    /** Зовётся на каждый замер, пять раз в секунду: новое соединение начинается с обычного звука и живой картинки. */
    public fun apply(sparing: Sparing)
}
