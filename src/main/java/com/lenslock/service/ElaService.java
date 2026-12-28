package com.lenslock.service;

import com.lenslock.forensics.Bytes;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Error Level Analysis: re-save the image at a known JPEG quality and amplify the difference.
 * Regions pasted in or retouched after the last save compress differently and stand out.
 */
@Service
public class ElaService {

    private static final float QUALITY = 0.90f;

    public byte[] errorLevels(byte[] bytes) throws IOException {
        BufferedImage decoded = Bytes.decode(bytes, 0);
        if (decoded == null) throw new UnsupportedOperationException("This format cannot be decoded for error level analysis.");
        BufferedImage original = Bytes.toRgb(decoded, 0);

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(buffer)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.setOutput(out);
            writer.write(null, new IIOImage(original, null, null), param);
        } finally {
            writer.dispose();
        }
        BufferedImage resaved = Bytes.toRgb(Bytes.decode(buffer.toByteArray(), 0), 0);

        int[] a = ((DataBufferInt) original.getRaster().getDataBuffer()).getData();
        int[] b = ((DataBufferInt) resaved.getRaster().getDataBuffer()).getData();
        int[] diff = new int[a.length];
        int max = 1;
        for (int i = 0; i < a.length; i++) {
            int dr = Math.abs(((a[i] >> 16) & 0xFF) - ((b[i] >> 16) & 0xFF));
            int dg = Math.abs(((a[i] >> 8) & 0xFF) - ((b[i] >> 8) & 0xFF));
            int db = Math.abs((a[i] & 0xFF) - (b[i] & 0xFF));
            diff[i] = (dr << 16) | (dg << 8) | db;
            max = Math.max(max, Math.max(dr, Math.max(dg, db)));
        }
        double gain = Math.min(40.0, 255.0 / max);
        BufferedImage out = new BufferedImage(original.getWidth(), original.getHeight(), BufferedImage.TYPE_INT_RGB);
        int[] o = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < diff.length; i++) {
            int r = (int) Math.min(255, ((diff[i] >> 16) & 0xFF) * gain);
            int g = (int) Math.min(255, ((diff[i] >> 8) & 0xFF) * gain);
            int bl = (int) Math.min(255, (diff[i] & 0xFF) * gain);
            o[i] = (r << 16) | (g << 8) | bl;
        }
        return Bytes.encode(Bytes.toRgb(out, 1800), "png");
    }
}
