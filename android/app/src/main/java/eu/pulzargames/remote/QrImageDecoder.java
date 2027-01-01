package eu.pulzargames.remote;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;

/** Single-threaded. The preview and QR decoder share the same center crop. */
final class QrImageDecoder {
    static final int PREVIEW = 384;
    private final QRCodeReader reader = new QRCodeReader();
    private final int side;
    private final byte[] y;

    QrImageDecoder(int width, int height) {
        side = Math.min(960, Math.min(width, height));
        y = new byte[side * side];
    }

    void load(ByteBuffer buffer, int width, int height, int rowStride, int pixelStride) {
        ByteBuffer plane = buffer.duplicate();
        int base = plane.position() + (height - side) / 2 * rowStride + (width - side) / 2 * pixelStride;
        for (int row = 0; row < side; row++) {
            int offset = base + row * rowStride;
            if (pixelStride == 1) {
                ((java.nio.Buffer)plane).position(offset);
                plane.get(y, row * side, side);
            } else {
                for (int col = 0; col < side; col++)
                    y[row * side + col] = plane.get(offset + col * pixelStride);
            }
        }
    }

    void preview(int[] out) {
        int p = 0;
        for (int row = 0; row < PREVIEW; row++) {
            int offset = (row * side / PREVIEW) * side;
            for (int col = 0; col < PREVIEW; col++) {
                int level = y[offset + col * side / PREVIEW] & 255;
                out[p++] = 0xff000000 | level * 0x010101;
            }
        }
    }

    String read() {
        var source = new PlanarYUVLuminanceSource(y, side, side, 0, 0, side, side, false);
        var image = new BinaryBitmap(new HybridBinarizer(source));
        // Normal camera frames need perspective correction. Perfectly aligned,
        // high-contrast displays can instead be sampled on an exact module grid.
        String text = decode(image, DecodeHintType.TRY_HARDER);
        if (text == null) text = decode(image, DecodeHintType.PURE_BARCODE);
        return text != null && text.length() <= 180 && text.startsWith("urpc:1:") ? text : null;
    }

    private String decode(BinaryBitmap image, DecodeHintType hint) {
        try {
            return reader.decode(image, Collections.singletonMap(hint, Boolean.TRUE)).getText();
        } catch (ReaderException | IllegalArgumentException noCode) {
            return null;
        } finally {
            reader.reset();
        }
    }

    void clear() { Arrays.fill(y, (byte) 0); }
}
