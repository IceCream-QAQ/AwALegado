package awalegado.mobile

import AVFoundation.*
import Foundation.*
import Legado.Paging.IVolumeButtons
import System.Func2
import System.IDisposable
import UIKit.*
import kotlin.math.abs

// Observe the output volume only while the reader is active. Do not reset it
// or suppress the system HUD. Ambient lets another app keep playing audio.
internal class IosVolumeButtons : IVolumeButtons {
    private var observer: IDisposable? = null
    private var foreground: IDisposable? = null
    private var background: IDisposable? = null
    private var turn: Func2<Boolean, Boolean>? = null
    private var generation = 0
    private val active get() = UIApplication.SharedApplication.ApplicationState == UIApplicationState.Active

    override fun Listen(page: Func2<Boolean, Boolean>?) {
        stop()
        foreground?.Dispose()
        background?.Dispose()
        foreground = null
        background = null
        turn = page
        if (page == null) return
        foreground = UIApplication.Notifications.ObserveDidBecomeActive { _, _ -> start() }
        background = UIApplication.Notifications.ObserveWillResignActive { _, _ -> stop() }
        if (active) start()
    }

    private fun start() {
        if (observer != null || turn == null) return
        val session = AVAudioSession.SharedInstance()
        if (session.SetCategory(AVAudioSessionCategory.Ambient) != null ||
            session.SetActive(true) != null) return
        val current = ++generation
        observer = session.AddObserver("outputVolume",
            NSKeyValueObservingOptions.Old or NSKeyValueObservingOptions.New) { change ->
            val old = change.OldValue as? NSNumber
            val now = change.NewValue as? NSNumber
            if (old != null && now != null) {
                val delta = now.FloatValue - old.FloatValue
                if (abs(delta) >= .001f) NSRunLoop.Main.BeginInvokeOnMainThread {
                    if (generation == current && active) turn?.invoke(delta < 0)
                }
            }
        }
    }

    private fun stop() {
        generation++
        val current = observer ?: return
        current.Dispose()
        observer = null
        AVAudioSession.SharedInstance().SetActive(false)
    }
}
