package cord.kasane.desktop

import cord.kasane.desktop.ui.runUi

fun main(args: Array<String>) {
    // Before ANY AWT/Swing class loads: tiling compositors need the JDK's non-reparenting mode,
    // otherwise XWayland window geometry is misread and grown areas stay unrendered black (#233).
    val wmMode = cord.kasane.desktop.TilingWm.applyNonReparentingIfNeeded()
    System.err.println("wm-nonreparenting: " + wmMode)
    if (args.firstOrNull() == "--verifier") exitDesktop(cord.kasane.desktop.verify.runVerifierHelper())
    if (args.firstOrNull() == "--login") exitDesktop(cord.kasane.desktop.login.runLoginHelper())
    if (args.firstOrNull() == "--connect-smoke") exitDesktop(runConnectSmoke())
    if (args.firstOrNull() == "--offline-smoke") exitDesktop(runOfflineSmoke())
    if (args.firstOrNull() == "--render") exitDesktop(runRender(java.io.File(args.getOrElse(1) { "/tmp/kasane-render" }), args.getOrNull(2)?.toDoubleOrNull() ?: 1.0))
    if (args.firstOrNull() == "--live") exitDesktop(runLive(args.drop(1)))
    if (args.firstOrNull() == "--play") exitDesktop(runPlay(args.drop(1)))
    if (args.firstOrNull() == "--switch-smoke") exitDesktop(runSwitchSmoke(args.drop(1)))
    if (args.firstOrNull() == "--playback-smoke") exitDesktop(runPlaybackSmoke())
    if (args.firstOrNull() == "--diag-smoke") exitDesktop(runDiagSmoke(args.drop(1)))
    if (args.firstOrNull() == "--probe-secrets") exitDesktop(runSecretsProbe())
    if (args.firstOrNull() == "--probe-account") exitDesktop(runAccountProbe(args.drop(1)))
    if (args.firstOrNull() == "--automix-record") exitDesktop(runAutomixRecord(args.drop(1)))
    if (args.firstOrNull() == "--probe-home-sections") exitDesktop(runHomeSectionsProbe(args.drop(1)))
    if (args.firstOrNull() == "--probe-ping") exitDesktop(runPingProbe(args.drop(1)))
    if (args.firstOrNull() == "--probe-tracking") exitDesktop(runTrackingProbe(args.drop(1)))
    if (args.firstOrNull() == "--probe-sync") exitDesktop(runSyncProbe(args.drop(1)))
    if (args.firstOrNull() == "--analyze-bench") exitDesktop(runAnalyzeBench(args.getOrElse(1) { "600" }.toIntOrNull() ?: 600))
    if (args.firstOrNull() == "--intel-smoke") exitDesktop(runIntelSmoke())
    if (args.firstOrNull() == "--work-smoke") exitDesktop(runWorkSmoke())
    if (args.firstOrNull() == "--work-visual") exitDesktop(runWorkVisual())
    if (args.firstOrNull() == "--stream-smoke") exitDesktop(runStreamSmoke())
    if (args.firstOrNull() == "--automix-smoke") exitDesktop(runAutomixSmoke())
    if (args.firstOrNull() == "--local-smoke") exitDesktop(runLocalSmoke())
    if (args.firstOrNull() == "--dsp-smoke") exitDesktop(runDspSmoke())
    if (args.firstOrNull() == "--key-probe") exitDesktop(runKeyProbe())
    if (args.firstOrNull() == "--idle") exitDesktop(runIdle(args.getOrElse(1) { "60" }.toIntOrNull() ?: 60))
    if (args.firstOrNull() == "--mpris") exitDesktop(runMpris(args.getOrElse(1) { "60" }.toIntOrNull() ?: 60, args.getOrNull(2)))
    if (args.firstOrNull() == "--smoke") exitDesktop(runSmoke(args.drop(1).joinToString(" ").ifBlank { "Daft Punk Around the World" }))
    if (args.firstOrNull() == "--reset-scale") {
        // Restore a launchable scale when a stored value crashes the app before Settings can open.
        cord.kasane.desktop.DesktopSettings(java.io.File(cord.kasane.desktop.dataDir, "settings.json"))
            .update { it.copy(uiScale = 1f) }
        println("uiScale reset to 100% in ${cord.kasane.desktop.dataDir}/settings.json")
    }
    // Crash capture before the Compose app exists: the handler writes a crash file under
    // <dataDir>/crashes whenever the diagnostics opt-in is on (seeded from settings.json).
    val initialSettings = DesktopSettings(java.io.File(dataDir, "settings.json"))
    cord.kasane.desktop.diagnostics.DesktopDiagnostics.installEarly(dataDir, initialSettings)
    // Boot DesktopApp and SystemScale on background threads while AWT/Skiko/Compose initialize.
    val bootPool = java.util.concurrent.Executors.newFixedThreadPool(2) { r ->
        Thread(r, "kasane-boot").apply { isDaemon = true }
    }
    val appFuture = java.util.concurrent.CompletableFuture.supplyAsync(
        { DesktopApp(preloadedSettings = initialSettings) },
        bootPool,
    )
    val scaleFuture = java.util.concurrent.CompletableFuture.supplyAsync(
        { SystemScale.detect() },
        bootPool,
    )
    appFuture.whenComplete { _, _ -> bootPool.shutdown() }
    System.err.println("wm-class: " + X11WmClass.apply(BuildInfo.installDirName))
    runUi(initialSettings = initialSettings, appFuture = appFuture, systemScaleFuture = scaleFuture)
    exitDesktop(0)
}
