package com.pulse.app.ui.components

import android.content.Context
import android.content.Intent
import com.pulse.app.domain.Track
import com.pulse.app.domain.party.shareText

fun sharePlaylist(context: Context, title: String, tracks: List<Track>) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, shareText(title, tracks))
    context.startActivity(Intent.createChooser(send, "Envoyer la playlist").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
