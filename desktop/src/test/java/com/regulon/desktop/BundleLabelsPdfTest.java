package com.regulon.desktop;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.regulon.sewing.domain.CuttingBundle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class BundleLabelsPdfTest {
    @TempDir Path folder;

    @Test
    void theQrCodeReadsBackAsTheBundleCode() throws Exception {
        var image = BundleLabelsPdf.qr("BND-0042", 230);
        int w = image.getWidth(), h = image.getHeight();
        var source = new RGBLuminanceSource(w, h, image.getRGB(0, 0, w, h, null, 0, w));
        assertEquals("BND-0042", new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText());
    }

    @Test
    void labelsArePrintedTenToAnA4Page() throws Exception {
        var bundles = new ArrayList<CuttingBundle>();
        for (int i = 1; i <= 12; i++)
            bundles.add(new CuttingBundle(i, "BND-%04d".formatted(i), 7, "CUT-0007", i, 12, i == 12 ? 5 : 20, i % 2 == 0 ? "A12" : null, "SO-0001", "PR-0001",
                    3, "TEE-01", "Basic tee", "M", "NAVY", 11, 0, 0, false));
        var file = folder.resolve("labels.pdf");
        BundleLabelsPdf.write(file, bundles);
        var pdf = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-"));
        assertTrue(pdf.contains("/Count 2 "), "12 labels need two pages");
    }
}
