package com.chefski.flank.platform

import android.content.Context
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.request.SuccessResult
import coil3.toBitmap
import com.chefski.flank.data.api.imageUrl
import com.chefski.flank.design.LogoLibrary

/** A logo for where Compose can't draw it: notifications and widgets. Null when it can't be loaded. */
suspend fun loadLogo(context: Context, loader: ImageLoader, logo: String?): Bitmap? {
    val url = imageUrl(logo) ?: return null
    return (loader.execute(LogoLibrary.logoRequest(context, url).build()) as? SuccessResult)?.image?.toBitmap()
}
