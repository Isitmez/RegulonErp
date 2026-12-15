package com.regulon.desktop;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.regulon.sewing.domain.CuttingBundle;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static com.regulon.desktop.QuotationPdf.*;

/**
 * A4 sheets of bundle labels, ten per page: a QR code of the bundle code (what the scanning station reads) and the
 * human-readable bundle code, order, style, size, colour, shade, pieces and cutting batch.
 */
final class BundleLabelsPdf {
    private static final int W = 1240, H = 1754, M = 60, GAP = 24, COLUMNS = 2, ROWS = 5, TOP = 110, BOTTOM = 90;
    private static final int LABEL_W = (W - 2 * M - GAP) / COLUMNS, LABEL_H = (H - TOP - BOTTOM - (ROWS - 1) * GAP) / ROWS, QR = 230;
    private static final Color GREY = new Color(100, 116, 139), LINE = new Color(214, 221, 233);

    private BundleLabelsPdf() { }

    static void write(Path path, List<CuttingBundle> bundles) throws IOException {
        if (bundles.isEmpty()) throw new IllegalArgumentException("There are no bundles to print.");
        int perPage = COLUMNS * ROWS, pages = (bundles.size() + perPage - 1) / perPage;
        var images = new ArrayList<BufferedImage>();
        for (int page = 0; page < pages; page++)
            images.add(page(bundles.subList(page * perPage, Math.min(bundles.size(), (page + 1) * perPage)), page + 1, pages));
        ReportExport.pdfImages(path, images, 595, 842);
    }

    private static BufferedImage page(List<CuttingBundle> bundles, int page, int pages) {
        var image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        var g = graphics(image);
        try {
            g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
            g.setColor(NAVY); text(g, "REGULON · Bundle labels", Fonts.BOLD.deriveFont(24f), M, 64);
            var first = bundles.getFirst();
            g.setColor(GREY); right(g, first.cuttingNumber() + " · " + first.productionNumber() + " · " + first.orderNumber(), Fonts.REGULAR.deriveFont(17f), W - M, 64);
            for (int i = 0; i < bundles.size(); i++)
                label(g, bundles.get(i), M + (i % COLUMNS) * (LABEL_W + GAP), TOP + (i / COLUMNS) * (LABEL_H + GAP));
            g.setColor(GREY); var foot = Fonts.REGULAR.deriveFont(14f);
            text(g, "Cut along the lines · scan the code at every operation", foot, M, H - 40);
            right(g, "Page " + page + " / " + pages, foot, W - M, H - 40);
        } finally { g.dispose(); }
        return image;
    }

    private static void label(Graphics2D g, CuttingBundle b, int x, int y) {
        g.setColor(LINE); g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{10f, 8f}, 0f));
        g.draw(new RoundRectangle2D.Double(x, y, LABEL_W, LABEL_H, 22, 22));
        g.setStroke(new BasicStroke(1f));
        int qy = y + (LABEL_H - QR) / 2;
        g.drawImage(qr(b.bundleCode(), QR), x + 22, qy, null);
        int tx = x + 22 + QR + 22, width = LABEL_W - (tx - x) - 20;
        g.setColor(NAVY); text(g, b.bundleCode(), Fonts.EXTRABOLD.deriveFont(34f), tx, y + 58);
        g.setColor(BLUE); text(g, "BUNDLE " + b.sequence() + " / " + b.bundles() + "  ·  " + Display.number(b.quantity()) + " PCS", Fonts.BOLD.deriveFont(16f), tx, y + 88);
        var body = Fonts.REGULAR.deriveFont(17f); var strong = Fonts.BOLD.deriveFont(19f);
        g.setColor(NAVY); text(g, clip(g, b.productCode() + " · " + b.productName(), strong, width), strong, tx, y + 128);
        g.setColor(INK);
        text(g, clip(g, "Size " + b.size() + "  ·  " + Display.title(b.colour()), body, width), body, tx, y + 160);
        text(g, clip(g, "Shade " + (b.shade() == null ? "—" : b.shade()), body, width), body, tx, y + 190);
        text(g, clip(g, "Order " + b.orderNumber(), body, width), body, tx, y + 220);
        g.setColor(GREY); text(g, clip(g, "Batch " + b.cuttingNumber() + " · " + b.productionNumber(), Fonts.REGULAR.deriveFont(15f), width), Fonts.REGULAR.deriveFont(15f), tx, y + 250);
    }

    /** A black-on-white QR code of {@code text}, {@code size} pixels square, drawn with whole-pixel modules for a sharp print. */
    static BufferedImage qr(String text, int size) {
        BitMatrix matrix;
        try {
            matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.MARGIN, 2, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET, "UTF-8"));
        } catch (WriterException failure) { throw new IllegalArgumentException("Cannot encode " + text + " as a QR code", failure); }
        int modules = matrix.getWidth(), scale = Math.max(1, size / modules), offset = (size - modules * scale) / 2;
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(Color.WHITE); g.fillRect(0, 0, size, size);
            g.setColor(Color.BLACK);
            for (int row = 0; row < modules; row++)
                for (int column = 0; column < modules; column++)
                    if (matrix.get(column, row)) g.fillRect(offset + column * scale, offset + row * scale, scale, scale);
        } finally { g.dispose(); }
        return image;
    }
}
