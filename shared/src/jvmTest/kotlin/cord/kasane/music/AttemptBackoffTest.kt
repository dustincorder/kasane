package cord.kasane.music

import cord.kasane.music.provider.AttemptBackoff
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttemptBackoffTest {
    private var clock = 1_000L
    private val backoff = AttemptBackoff({ clock }, cooldownMs = 100)

    @Test fun aRefusedTransportIsSkippedUntilTheCooldownEnds() {
        assertTrue(backoff.allowed("sabr:WEB_REMIX"))
        backoff.failed("sabr:WEB_REMIX")
        assertFalse(backoff.allowed("sabr:WEB_REMIX"))
        clock += 101
        assertTrue(backoff.allowed("sabr:WEB_REMIX"), "retried after the cooldown: a mechanism that starts working is found again")
    }

    @Test fun otherProfilesAreUnaffectedAndASuccessClears() {
        backoff.failed("sabr:WEB_REMIX")
        assertTrue(backoff.allowed("sabr:IOS"))
        backoff.succeeded("sabr:WEB_REMIX")
        assertTrue(backoff.allowed("sabr:WEB_REMIX"))
    }
}
