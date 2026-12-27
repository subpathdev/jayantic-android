package de.subpath.jayantic.device

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import de.subpath.jayantic.handoff.ShareStarter

/**
 * Starts a share as an `ACTION_SEND` intent limited to one package. [context] must be an
 * activity: the share is started from a button on screen.
 */
fun newIntentShareStarter(context: Context): ShareStarter = ShareStarter { share ->
    val intent = Intent(Intent.ACTION_SEND)
        .setPackage(share.packageName)
        .setType(share.mimeType)
        .putExtra(Intent.EXTRA_TEXT, share.text)
    try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
