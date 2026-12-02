package io.github.barksandbytes.workdashboard.sync

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR code modules for [text], row by row (true = dark), with a 2-module quiet zone. */
fun qrModules(text: String): Pair<Int, BooleanArray> {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2))
    val size = m.width
    return size to BooleanArray(size * size) { m.get(it % size, it / size) }
}
