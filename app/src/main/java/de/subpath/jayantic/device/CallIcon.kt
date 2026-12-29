package de.subpath.jayantic.device

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import de.subpath.jayantic.R
import java.io.File
import java.io.IOException

private const val SIZE_PX = 256

/**
 * The call's icon as a `content://` address for in-call views outside the app (Android Auto, a
 * watch). Those need an image file behind a [FileProvider]; Core-Telecom grants each of them read
 * access. Null if the file can't be written: the call then goes without an icon.
 */
internal fun callIconUri(context: Context): Uri? = try {
    val directory = File(context.filesDir, "call-icon").apply { mkdirs() }
    val file = File(directory, "call-icon.png")
    val bitmap = checkNotNull(context.getDrawable(R.drawable.ic_call_icon)).toBitmap(SIZE_PX, SIZE_PX)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    FileProvider.getUriForFile(context, "${context.packageName}.callicon", file)
} catch (e: IOException) {
    null
}
