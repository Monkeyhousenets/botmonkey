package com.monkeyhouse.claudebubble

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile "Claude bubble": lit while the bubble is on. Tapping it when off opens the
 * turn-on steps (ClaudeBubbleActivity, which needs a screen for Android's consent dialog); tapping
 * it when on closes the bubble.
 */
class ClaudeBubbleTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (ClaudeBubbleService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (ClaudeBubbleService.running) {
            stopService(Intent(this, ClaudeBubbleService::class.java))
            qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
            return
        }
        if (isLocked) unlockAndRun { openTurnOn() } else openTurnOn()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openTurnOn() {
        val intent = Intent(this, ClaudeBubbleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14 refuses the plain-Intent version for apps targeting 34+.
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
