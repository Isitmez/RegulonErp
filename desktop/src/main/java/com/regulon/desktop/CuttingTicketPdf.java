package com.regulon.desktop;

import com.regulon.cutting.domain.CuttingLay;
import com.regulon.cutting.domain.CuttingStatus;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import static com.regulon.desktop.QuotationPdf.*;

/**
 * A4 cutting ticket for the cutting room: marker and spreading data, pieces and bundles per size, the lots and rolls to
 * spread, and signature lines. Bundles hold {@value #BUNDLE} pieces; the last bundle of a size may be smaller.
 */
final class CuttingTicketPdf {
    static final int BUNDLE = 20;
    private static final int W = 1240, H = 1754, M = 90, ROW = 50;
    private static final Color GREY = new Color(100, 116, 139), LINE = new Color(230, 234, 242), HEAD = new Color(238, 243, 255),
            STRIPE = new Color(250, 251, 254), PANEL = new Color(243, 246, 252), GREEN = new Color(18, 196, 139);

    private CuttingTicketPdf() { }

    static void write(Path path, CuttingLay lay) throws IOException {
        var image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        var g = graphics(image);
        try {
            g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
            g.setPaint(new GradientPaint(0, 0, BLUE, W, 0, GREEN)); g.fillRect(0, 0, W, 14);
            g.setColor(NAVY); text(g, "REGULON", Fonts.EXTRABOLD.deriveFont(46f), M, 112);
            g.setColor(GREY); text(g, "Textile production", Fonts.REGULAR.deriveFont(17f), M, 140);
            g.setColor(NAVY); right(g, "CUTTING TICKET", Fonts.BOLD.deriveFont(38f), W - M, 108);
            var small = Fonts.REGULAR.deriveFont(19f); g.setColor(GREY);
            right(g, "Lay " + lay.layNumber(), small, W - M, 144);
            right(g, "Order " + lay.orderNumber() + " · " + lay.customer(), small, W - M, 172);
            right(g, "Planned " + Display.time(lay.createdAt()), small, W - M, 200);

            // Style and marker panels.
            int half = (W - 2 * M - 24) / 2;
            g.setColor(PANEL); g.fill(new RoundRectangle2D.Double(M, 240, half, 200, 24, 24)); g.fill(new RoundRectangle2D.Double(M + half + 24, 240, half, 200, 24, 24));
            var caption = Fonts.BOLD.deriveFont(14f); var body = Fonts.REGULAR.deriveFont(18f); var strong = Fonts.BOLD.deriveFont(24f);
            g.setColor(BLUE); text(g, "STYLE", caption, M + 26, 278); text(g, "MARKER & SPREADING", caption, M + half + 50, 278);
            g.setColor(NAVY); text(g, clip(g, lay.productCode() + " · " + lay.productName(), strong, half - 50), strong, M + 26, 316);
            g.setColor(INK); text(g, "Colour: " + Display.title(lay.colour()), body, M + 26, 350);
            text(g, clip(g, "Fabric: " + (lay.fabric() == null ? "—" : lay.fabric().code() + " · " + lay.fabric().name()), body, half - 50), body, M + 26, 380);
            if (lay.fabric() != null && (lay.fabric().widthMm() != null || lay.fabric().gsm() != null))
                text(g, (lay.fabric().widthMm() == null ? "" : "Width " + Display.quantity(lay.fabric().widthMm() * 100L) + " cm   ") + (lay.fabric().gsm() == null ? "" : lay.fabric().gsm() + " g/m²"), body, M + 26, 410);
            g.setColor(NAVY); text(g, lay.plies() + " plies × " + Display.quantity(lay.markerLengthMm()) + " m", strong, M + half + 50, 316);
            g.setColor(INK); text(g, "End allowance " + Display.quantity(lay.endAllowanceMm() * 100L) + " cm per ply", body, M + half + 50, 350);
            text(g, lay.garments() + " garments per marker · " + Display.number(lay.pieces()) + " pieces", body, M + half + 50, 380);
            if (lay.fabric() != null) text(g, "Fabric to spread " + FloorKit.qty(lay.plannedFabric(), lay.fabric().unit()), body, M + half + 50, 410);

            // Sizes and bundles.
            int top = 490;
            g.setColor(NAVY); text(g, "Sizes and bundles", Fonts.BOLD.deriveFont(22f), M, top);
            top += 20;
            g.setColor(HEAD); g.fill(new RoundRectangle2D.Double(M, top, W - 2 * M, 44, 16, 16));
            g.setColor(GREY); var head = Fonts.BOLD.deriveFont(15f);
            text(g, "SIZE", head, M + 18, top + 28); text(g, "BATCH", head, 230, top + 28); text(g, "WORK ORDER", head, 400, top + 28);
            right(g, "RATIO", head, 660, top + 28); right(g, "PIECES", head, 790, top + 28); text(g, "BUNDLES (" + BUNDLE + " PCS)", head, 830, top + 28);
            int y = top + 48, bundle = 1; long pieces = 0;
            List<CuttingLay.Batch> batches = lay.batches().stream().filter(b -> b.status() != CuttingStatus.CANCELLED).toList();
            for (int i = 0; i < batches.size(); i++) {
                var b = batches.get(i);
                if (i % 2 == 1) { g.setColor(STRIPE); g.fillRect(M, y, W - 2 * M, ROW); }
                g.setColor(LINE); g.fillRect(M, y + ROW - 1, W - 2 * M, 1);
                long count = (b.quantity() + BUNDLE - 1) / BUNDLE, last = b.quantity() - (count - 1) * BUNDLE;
                String bundles = "#" + bundle + (count > 1 ? "–#" + (bundle + count - 1) : "") + (last == BUNDLE || count == 1 ? "" : "  (last " + last + ")");
                if (count == 1) bundles = "#" + bundle + "  (" + b.quantity() + ")";
                g.setColor(NAVY); text(g, b.size(), Fonts.BOLD.deriveFont(18f), M + 18, y + 32);
                g.setColor(INK); var cell = Fonts.REGULAR.deriveFont(16f);
                text(g, b.cuttingNumber(), cell, 230, y + 32); text(g, b.productionNumber(), cell, 400, y + 32);
                right(g, Integer.toString(b.ratio()), cell, 660, y + 32);
                g.setColor(NAVY); right(g, Display.number(b.quantity()), Fonts.BOLD.deriveFont(16f), 790, y + 32);
                g.setColor(INK); text(g, clip(g, bundles, cell, W - M - 850), cell, 830, y + 32);
                bundle += (int) count; pieces += b.quantity(); y += ROW;
            }
            g.setColor(GREY); right(g, "Total pieces", Fonts.REGULAR.deriveFont(17f), 660, y + 34);
            g.setColor(NAVY); right(g, Display.number(pieces), Fonts.EXTRABOLD.deriveFont(22f), 790, y + 34);

            // Lots and rolls.
            y += 90;
            g.setColor(NAVY); text(g, "Rolls and materials to issue", Fonts.BOLD.deriveFont(22f), M, y);
            y += 20;
            g.setColor(HEAD); g.fill(new RoundRectangle2D.Double(M, y, W - 2 * M, 44, 16, 16));
            g.setColor(GREY);
            text(g, "MATERIAL", head, M + 18, y + 28); text(g, "LOT / ROLL", head, 560, y + 28); text(g, "WAREHOUSE", head, 790, y + 28); right(g, "RESERVED", head, W - M - 18, y + 28);
            y += 48;
            int max = (H - 330 - y) / ROW;
            var rolls = lay.rolls();
            for (int i = 0; i < Math.min(rolls.size(), max); i++) {
                var r = rolls.get(i);
                if (i % 2 == 1) { g.setColor(STRIPE); g.fillRect(M, y, W - 2 * M, ROW); }
                g.setColor(LINE); g.fillRect(M, y + ROW - 1, W - 2 * M, 1);
                var cell = Fonts.REGULAR.deriveFont(16f);
                g.setColor(NAVY); text(g, clip(g, r.materialCode() + " · " + r.materialName(), Fonts.BOLD.deriveFont(16f), 440), Fonts.BOLD.deriveFont(16f), M + 18, y + 32);
                g.setColor(INK); text(g, r.lotCode() + (r.rollCode().isEmpty() ? "" : " / " + r.rollCode()), cell, 560, y + 32);
                text(g, r.warehouse(), cell, 790, y + 32); right(g, FloorKit.qty(r.allocated(), r.unit()), Fonts.BOLD.deriveFont(16f), W - M - 18, y + 32);
                y += ROW;
            }
            if (rolls.size() > max) { g.setColor(GREY); text(g, "+ " + (rolls.size() - max) + " more lot(s) — see the lay in REGULON", Fonts.REGULAR.deriveFont(16f), M + 18, y + 30); }
            if (rolls.isEmpty()) { g.setColor(GREY); text(g, "Nothing reserved yet.", Fonts.REGULAR.deriveFont(16f), M + 18, y + 30); }

            // Signatures.
            int sy = H - 250, width = (W - 2 * M - 40) / 3;
            g.setColor(GREY); var sign = Fonts.REGULAR.deriveFont(16f);
            String[] who = {"Spread by", "Cut by", "Checked by"};
            for (int i = 0; i < 3; i++) {
                int x = M + i * (width + 20);
                g.setColor(LINE); g.fillRect(x, sy + 60, width, 2);
                g.setColor(GREY); text(g, who[i], sign, x, sy + 90); text(g, "Date / time", Fonts.REGULAR.deriveFont(13f), x, sy + 114);
            }
            g.setColor(LINE); g.fillRect(M, H - 90, W - 2 * M, 1);
            g.setColor(GREY); var foot = Fonts.REGULAR.deriveFont(14f);
            text(g, "Prepared with REGULON · keep this ticket with the bundles until sewing receives them", foot, M, H - 58);
            right(g, "Page 1 / 1", foot, W - M, H - 58);
        } finally { g.dispose(); }
        ReportExport.pdfImages(path, List.of(image), 595, 842);
    }
}
