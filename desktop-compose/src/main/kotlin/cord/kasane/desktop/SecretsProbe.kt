package cord.kasane.desktop

import cord.kasane.desktop.auth.SecretServiceStore
import cord.kasane.music.auth.AccountSession

/**
 * `--probe-secrets` — exercises the exact production session-storage path of THIS binary in THIS
 * runtime environment, without touching the user's real session. Prints structured lines for
 * release verification: constructing the store, probing the service, the write→read→clear
 * roundtrip of a throwaway item (never the real "youtube-session" key — that one is only
 * checked for presence, never read out or overwritten). Exit 0 when the roundtrip is fully
 * healthy, 1 otherwise, so smoke harnesses can assert on it.
 */
fun runSecretsProbe(): Int {
    println("SECRETS-PROBE channel=${BuildInfo.channel} schema=${BuildInfo.secretSchema}")
    var failures = 0

    // 1. Construction + probe, mirroring DesktopApp's wiring exactly.
    val store = runCatching {
        SecretServiceStore(BuildInfo.secretSchema).also {
            val probe = it.probe()
            println("SECRETS-PROBE probe=$probe")
        }
    }.getOrElse {
        println("SECRETS-PROBE construct=FAIL ${it.javaClass.simpleName}: ${it.message}")
        return 1
    }

    // 2. Real session item — presence only, never content.
    val realPresent = runCatching { store.read() != null }
        .getOrElse { println("SECRETS-PROBE real-read=ERROR ${it.message}"); failures++; false }
    println("SECRETS-PROBE real-session-present=$realPresent")

    // 3. Write→read→clear roundtrip of a throwaway item under the same schema.
    val probeItem = "kasane-write-probe"
    val probeStore = SecretServiceStore(BuildInfo.secretSchema, item = probeItem)
    val probeSession = AccountSession(
        cookie = "SAPISID=kasane-probe", authUser = 0, channelId = null,
        delegatedSessionId = null, visitorData = null, dataSyncId = null)
    runCatching { probeStore.write(probeSession) }
        .onSuccess { println("SECRETS-PROBE write=OK") }
        .onFailure {
            println("SECRETS-PROBE write=FAIL ${it.javaClass.simpleName}: ${it.message}")
            failures++
        }
    val roundtrip = runCatching { probeStore.read()?.cookie == "SAPISID=kasane-probe" }.getOrDefault(false)
    println("SECRETS-PROBE readback=${if (roundtrip) "OK" else "FAIL"}")
    if (!roundtrip) failures++
    runCatching { probeStore.clear() }
        .onSuccess { println("SECRETS-PROBE clear=OK") }
        .onFailure { println("SECRETS-PROBE clear=FAIL ${it.message}"); failures++ }
    val gone = runCatching { probeStore.read() == null }.getOrDefault(true)
    println("SECRETS-PROBE post-clear-absent=$gone")
    if (!gone) failures++

    println("SECRETS-PROBE result=${if (failures == 0) "PASS" else "FAIL failures=$failures"}")
    return if (failures == 0) 0 else 1
}
