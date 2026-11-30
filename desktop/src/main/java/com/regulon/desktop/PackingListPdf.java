package com.regulon.desktop;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import static com.regulon.desktop.QuotationPdf.*;

/** A4 packing list: ship-to and shipment details, carton ranges per style / colour / size, totals and weights. */
final class PackingListPdf {
    private PackingListPdf() { }

    record Line(String style, String code, String colour, String size, long pieces) { }

    record Doc(String shipmentNumber, String orderNumber, String customer, String receiver, String address, LocalDate dispatch, String carrier,
               String tracking, int piecesPerCarton, List<Line> lines, Long grossWeightG, Long netWeightG) {
        Doc { lines = List.copyOf(lines); }
    }

    private static final int W = 1240, H = 1754, M = 90, ROW = 54, FIRST_TOP = 470, NEXT_TOP = 200, BOTTOM = 1520;
    private static final Color GREY = new Color(100, 116, 139), INK = new Color(22, 38, 60), LINE = new Color(230, 234, 242),
            HEAD = new Color(238, 243, 255), STRIPE = new Color(250, 251, 254), PANEL = new Color(243, 246, 252), BLUE = new Color(30, 94, 255), GREEN = new Color(18, 196, 139);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    static void write(Path path, Doc doc) throws IOException {
        // Carton ranges: every line is packed on its own, cartons are numbered through the shipment.
        var rows = new ArrayList<String[]>(); long carton = 1, cartons = 0, pieces = 0;
        for (var line : doc.lines()) {
            long count = (line.pieces() + doc.piecesPerCarton() - 1) / doc.piecesPerCarton();
            long last = line.pieces() - (count - 1) * doc.piecesPerCarton();
            String range = count == 1 ? Long.toString(carton) : carton + " – " + (carton + count - 1);
            String perCarton = count == 1 || last == doc.piecesPerCarton() ? Integer.toString(doc.piecesPerCarton()) : doc.piecesPerCarton() + " (last " + last + ")";
            if (count == 1) perCarton = Long.toString(line.pieces());
            rows.add(new String[]{range, line.style(), line.code(), line.colour(), line.size(), perCarton, Display.number(count), Display.number(line.pieces())});
            carton += count; cartons += count; pieces += line.pieces();
        }
        int firstRows = (BOTTOM - FIRST_TOP - 50) / ROW, nextRows = (BOTTOM - NEXT_TOP - 50) / ROW;
        var ranges = new ArrayList<int[]>(); int index = 0;
        do { int end = Math.min(rows.size(), index + (ranges.isEmpty() ? firstRows : nextRows)); ranges.add(new int[]{index, end}); index = end; } while (index < rows.size());
        var last = ranges.getLast();
        int after = (ranges.size() == 1 ? FIRST_TOP : NEXT_TOP) + 50 + (last[1] - last[0]) * ROW;
        boolean fits = after + 260 < H - 100;
        if (!fits) ranges.add(new int[]{rows.size(), rows.size()});
        var pages = new ArrayList<BufferedImage>();
        for (int i = 0; i < ranges.size(); i++) {
            boolean final_ = i == ranges.size() - 1;
            pages.add(page(doc, rows, i == 0, ranges.get(i)[0], ranges.get(i)[1], i + 1, ranges.size(), final_ ? (fits ? after : NEXT_TOP + 50) : -1, cartons, pieces));
        }
        ReportExport.pdfImages(path, pages, 595, 842);
    }

    private static BufferedImage page(Doc doc, List<String[]> rows, boolean first, int from, int to, int page, int pages, int totalsY, long cartons, long pieces) {
        var image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        var g = graphics(image);
        try {
            g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
            g.setPaint(new GradientPaint(0, 0, BLUE, W, 0, GREEN)); g.fillRect(0, 0, W, 14);
            g.setColor(NAVY); text(g, "REGULON", Fonts.EXTRABOLD.deriveFont(46f), M, 112);
            g.setColor(GREY); text(g, "Textile production", Fonts.REGULAR.deriveFont(17f), M, 140);
            g.setColor(NAVY); right(g, "PACKING LIST", Fonts.BOLD.deriveFont(40f), W - M, 108);
            var small = Fonts.REGULAR.deriveFont(19f); g.setColor(GREY);
            right(g, "Shipment " + doc.shipmentNumber(), small, W - M, 144);
            right(g, "Order " + doc.orderNumber(), small, W - M, 172);
            right(g, "Dispatch " + (doc.dispatch() == null ? "—" : DATE.format(doc.dispatch())), small, W - M, 200);
            int top = first ? FIRST_TOP : NEXT_TOP;
            if (first) {
                int half = (W - 2 * M - 24) / 2;
                g.setColor(PANEL); g.fill(new RoundRectangle2D.Double(M, 240, half, 180, 24, 24)); g.fill(new RoundRectangle2D.Double(M + half + 24, 240, half, 180, 24, 24));
                g.setColor(BLUE); var caption = Fonts.BOLD.deriveFont(14f);
                text(g, "SHIP TO", caption, M + 26, 278); text(g, "CARRIER", caption, M + half + 50, 278);
                g.setColor(NAVY); text(g, clip(g, doc.receiver() == null ? doc.customer() : doc.receiver(), Fonts.BOLD.deriveFont(22f), half - 50), Fonts.BOLD.deriveFont(22f), M + 26, 314);
                g.setColor(INK); var body = Fonts.REGULAR.deriveFont(17f);
                var address = wrap(g, doc.address() == null ? "Address not entered" : doc.address(), body, half - 50);
                for (int i = 0; i < Math.min(3, address.size()); i++) text(g, clip(g, address.get(i), body, half - 50), body, M + 26, 346 + i * 26);
                g.setColor(NAVY); text(g, doc.carrier() == null ? "Not set" : doc.carrier(), Fonts.BOLD.deriveFont(22f), M + half + 50, 314);
                g.setColor(INK); text(g, "Tracking: " + (doc.tracking() == null ? "—" : doc.tracking()), body, M + half + 50, 346);
                text(g, "Customer: " + doc.customer(), body, M + half + 50, 372);
                text(g, doc.piecesPerCarton() + " pieces per carton", body, M + half + 50, 398);
            }
            g.setColor(HEAD); g.fill(new RoundRectangle2D.Double(M, top, W - 2 * M, 46, 16, 16));
            g.setColor(GREY); var head = Fonts.BOLD.deriveFont(15f);
            text(g, "CARTONS", head, M + 18, top + 29); text(g, "STYLE", head, 260, top + 29); text(g, "COLOUR", head, 600, top + 29); text(g, "SIZE", head, 740, top + 29);
            right(g, "PCS / CARTON", head, 960, top + 29); right(g, "CARTONS", head, 1050, top + 29); right(g, "PIECES", head, W - M - 18, top + 29);
            int y = top + 50;
            for (int i = from; i < to; i++) {
                var r = rows.get(i);
                if ((i - from) % 2 == 1) { g.setColor(STRIPE); g.fillRect(M, y, W - 2 * M, ROW); }
                g.setColor(LINE); g.fillRect(M, y + ROW - 1, W - 2 * M, 1);
                var body = Fonts.REGULAR.deriveFont(16f);
                g.setColor(NAVY); text(g, r[0], Fonts.BOLD.deriveFont(16f), M + 18, y + 33);
                text(g, clip(g, r[1], Fonts.BOLD.deriveFont(16f), 320), Fonts.BOLD.deriveFont(16f), 260, y + 26);
                g.setColor(GREY); text(g, r[2], Fonts.REGULAR.deriveFont(13f), 260, y + 45);
                g.setColor(INK); text(g, clip(g, r[3], body, 130), body, 600, y + 33); text(g, r[4], body, 740, y + 33);
                right(g, r[5], body, 960, y + 33); right(g, r[6], body, 1050, y + 33);
                g.setColor(NAVY); right(g, r[7], Fonts.BOLD.deriveFont(16f), W - M - 18, y + 33);
                y += ROW;
            }
            if (totalsY >= 0) {
                int ty = totalsY + 40;
                g.setColor(GREY); right(g, "Total cartons", Fonts.REGULAR.deriveFont(18f), 960, ty);
                g.setColor(NAVY); right(g, Display.number(cartons), Fonts.EXTRABOLD.deriveFont(26f), W - M, ty);
                g.setColor(GREY); right(g, "Total pieces", Fonts.REGULAR.deriveFont(18f), 960, ty + 44);
                g.setColor(NAVY); right(g, Display.number(pieces), Fonts.EXTRABOLD.deriveFont(26f), W - M, ty + 44);
                if (doc.grossWeightG() != null || doc.netWeightG() != null) {
                    g.setColor(GREY); right(g, "Gross / net weight", Fonts.REGULAR.deriveFont(18f), 960, ty + 88);
                    g.setColor(NAVY); right(g, kg(doc.grossWeightG()) + " / " + kg(doc.netWeightG()), Fonts.BOLD.deriveFont(20f), W - M, ty + 88);
                }
                g.setPaint(new GradientPaint(M, ty + 118, BLUE, W - M, ty + 118, GREEN)); g.fillRect(M, ty + 118, W - 2 * M, 3);
                g.setColor(GREY);
                text(g, "•  Each style, colour and size is packed in its own cartons; the last carton of a line may be partly filled.", Fonts.REGULAR.deriveFont(16f), M, ty + 160);
                text(g, "•  Please check the carton count on arrival and report differences with the shipment number.", Fonts.REGULAR.deriveFont(16f), M, ty + 188);
            }
            g.setColor(LINE); g.fillRect(M, H - 90, W - 2 * M, 1);
            g.setColor(GREY); var foot = Fonts.REGULAR.deriveFont(14f);
            text(g, "Prepared with REGULON", foot, M, H - 58);
            right(g, "Page " + page + " / " + pages, foot, W - M, H - 58);
        } finally { g.dispose(); }
        return image;
    }

    private static String kg(Long grams) { return grams == null ? "—" : Display.quantity(grams) + " kg"; }
}
