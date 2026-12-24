package n7.bondcast.stream

import n7.bondcast.alerts.DonationWords
import n7.bondcast.alerts.MessageSample
import n7.bondcast.feature.stream.generated.resources.*
import org.jetbrains.compose.resources.getString

/** Слова на карточке доната. Спрашиваем каждый раз: язык телефона могли сменить. */
public suspend fun donationWords(): DonationWords =
    DonationWords(anonymous = getString(Res.string.donation_anonymous), voice = getString(Res.string.donation_voice))

/** Сообщение для пробы награды, которая читает вслух. */
public suspend fun messageSample(): MessageSample =
    MessageSample(name = getString(Res.string.memes_sample_name), text = getString(Res.string.memes_sample_text))
