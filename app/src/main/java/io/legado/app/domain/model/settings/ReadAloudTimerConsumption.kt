package io.legado.app.domain.model.settings

/** A completion belongs only to the exact timer selection that armed the service. */
internal fun consumeChapterTimerSetting(
    settings: ReadAloudSettings,
    revision: String,
    previousRemaining: Int,
    remaining: Int,
): ReadAloudSettings = if (
    settings.timerMode == ReadAloudTimerMode.Chapter.storageValue &&
    settings.timerRevision == revision &&
    settings.timerChapters == previousRemaining && remaining in 0 until previousRemaining
) {
    settings.copy(timerChapters = remaining)
} else {
    settings
}

/** Consume only the minute selection whose countdown naturally expired. */
internal fun consumeMinuteTimerSetting(
    settings: ReadAloudSettings,
    revision: String,
): ReadAloudSettings = if (
    settings.timerMode == ReadAloudTimerMode.Minute.storageValue &&
    settings.timerRevision == revision && settings.ttsTimer > 0
) {
    settings.copy(ttsTimer = 0)
} else {
    settings
}
