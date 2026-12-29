/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver.qr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Blank border around the code, in modules, as the QR standard asks. */
private const val QUIET_ZONE_MODULES = 4

/**
 * Draws a QR code, black on white.
 *
 * @param content text to encode, such as a session's pairing URL
 * @param sizePx wanted width and height in pixels
 * @return a square bitmap holding the code
 * @throws IllegalArgumentException if [content] is empty or [sizePx] is
 * negative
 * @throws com.google.zxing.WriterException if [content] is too long
 */
public fun createQrCode(content: String, sizePx: Int): Bitmap {
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        sizePx,
        sizePx,
        mapOf(EncodeHintType.MARGIN to QUIET_ZONE_MODULES)
    )
    val width = matrix.width
    val pixels = IntArray(width * matrix.height) {
        if (matrix[it % width, it / width]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(
        pixels,
        width,
        matrix.height,
        Bitmap.Config.ARGB_8888
    )
}
