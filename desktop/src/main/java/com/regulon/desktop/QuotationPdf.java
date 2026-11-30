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
import java.util.Map;

/** Renders a designed A4 quotation (150 dpi pages) and writes it through {@link ReportExport#pdfImages}. */
final class QuotationPdf {
    private QuotationPdf() { }

    /** One style and colour with its size breakdown, priced in {@code currency}. */
    record Line(String style, String code, String colour, String sizes, long quantity, String currency, long unitPriceMinor, long amountMinor) { }

    record Quote(String number, String customer, LocalDate date, int validDays, List<Line> lines, Map<String, Long> totals,
                 Long totalBaseMinor, String ratesNote, List<String> notes) {
        Quote { lines = List.copyOf(lines); totals = Map.copyOf(totals); notes = List.copyOf(notes); }
    }

    private static final int W = 1240, H = 1754, M = 90, ROW = 66, TABLE_TOP = 420, PAGE_BOTTOM = 1560;
    private static final Color NAVY = new Color(11, 18, 32), INK = new Color(22, 38, 60), GREY = new Color(100, 116, 139), BLUE = new Color(30, 94, 255),
            GREEN = new Color(18, 196, 139), LINE = new Color(230, 234, 242), HEAD = new Color(238, 243, 255), STRIPE = new Color(250, 251, 254), PANEL = new Color(243, 246, 252);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    static void write(Path path, Quote quote) throws IOException {
        int size = quote.lines().size();
        int firstPageRows = (PAGE_BOTTOM - TABLE_TOP - 50) / ROW, nextPageRows = (PAGE_BOTTOM - 200 - 50) / ROW;
        var ranges = new ArrayList<int[]>();
        int index = 0;
        do {
            int end = Math.min(size, index + (ranges.isEmpty() ? firstPageRows : nextPageRows));
            ranges.add(new int[]{index, end});
            index = end;
        } while (index < size);
        // Totals and notes need room below the last rows; they move to a page of their own when they do not fit.
        var last = ranges.getLast();
        int afterRows = (ranges.size() == 1 ? TABLE_TOP : 200) + 50 + (last[1] - last[0]) * ROW;
        int needed = 200 + 50 * quote.totals().size() + 28 * quote.notes().size();
        boolean fits = afterRows + needed < H - 100;
        if (!fits) ranges.add(new int[]{size, size});
        var pages = new ArrayList<BufferedImage>();
        for (int i = 0; i < ranges.size(); i++) pages.add(page(quote, i == 0, ranges.get(i)[0], ranges.get(i)[1]));
        for (int i = 0; i < pages.size(); i++) {
            boolean final_ = i == pages.size() - 1;
            finish(pages.get(i), quote, final_, i + 1, pages.size(), final_ ? (fits ? afterRows : 250) : 0);
        }
        ReportExport.pdfImages(path, pages, 595, 842);
    }

    private static BufferedImage page(Quote quote, boolean first, int from, int to) {
        var image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        var g = graphics(image);
        try {
            g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
            g.setPaint(new GradientPaint(0, 0, BLUE, W, 0, GREEN)); g.fillRect(0, 0, W, 14);
            g.setColor(NAVY); text(g, "REGULON", Fonts.EXTRABOLD.deriveFont(46f), M, 112);
            g.setColor(GREY); text(g, "Textile production", Fonts.REGULAR.deriveFont(17f), M, 140);
            g.setColor(NAVY); right(g, "QUOTATION", Fonts.BOLD.deriveFont(40f), W - M, 108);
            g.setColor(GREY);
            var small = Fonts.REGULAR.deriveFont(19f);
            right(g, "No. " + quote.number(), small, W - M, 144);
            right(g, "Date  " + DATE.format(quote.date()), small, W - M, 172);
            right(g, "Valid until  " + DATE.format(quote.date().plusDays(quote.validDays())), small, W - M, 200);
            int top = first ? TABLE_TOP : 200;
            if (first) {
                g.setColor(PANEL); g.fill(new RoundRectangle2D.Double(M, 240, W - 2 * M, 112, 24, 24));
                g.setColor(BLUE); text(g, "PREPARED FOR", Fonts.BOLD.deriveFont(14f), M + 28, 280);
                g.setColor(NAVY); text(g, quote.customer(), Fonts.BOLD.deriveFont(28f), M + 28, 322);
            }
            g.setColor(HEAD); g.fill(new RoundRectangle2D.Double(M, top, W - 2 * M, 46, 16, 16));
            g.setColor(GREY); var head = Fonts.BOLD.deriveFont(15f);
            text(g, "STYLE", head, M + 18, top + 29); text(g, "COLOUR", head, 405, top + 29); text(g, "SIZES", head, 520, top + 29);
            right(g, "QTY", head, 855, top + 29); right(g, "UNIT PRICE", head, 975, top + 29); right(g, "AMOUNT", head, W - M - 18, top + 29);
            int y = top + 50;
            for (int i = from; i < to; i++) {
                var line = quote.lines().get(i);
                if ((i - from) % 2 == 1) { g.setColor(STRIPE); g.fillRect(M, y, W - 2 * M, ROW); }
                g.setColor(LINE); g.fillRect(M, y + ROW - 1, W - 2 * M, 1);
                g.setColor(NAVY); text(g, clip(g, line.style(), Fonts.BOLD.deriveFont(18f), 290), Fonts.BOLD.deriveFont(18f), M + 18, y + 30);
                g.setColor(GREY); text(g, line.code(), Fonts.REGULAR.deriveFont(14f), M + 18, y + 52);
                g.setColor(INK); var body = Fonts.REGULAR.deriveFont(17f);
                var colourFont = Fonts.REGULAR.deriveFont(16f);
                text(g, clip(g, line.colour(), colourFont, 112), colourFont, 405, y + 40);
                var sizeFont = Fonts.REGULAR.deriveFont(15f);
                var sizeLines = wrap(g, line.sizes(), sizeFont, 265);
                if (sizeLines.size() == 1) text(g, sizeLines.getFirst(), sizeFont, 520, y + 40);
                else { text(g, sizeLines.get(0), sizeFont, 520, y + 30); text(g, clip(g, sizeLines.get(1), sizeFont, 265), sizeFont, 520, y + 52); }
                right(g, Display.number(line.quantity()), body, 855, y + 40);
                right(g, Display.money(line.unitPriceMinor(), line.currency()), body, 975, y + 40);
                g.setColor(NAVY); right(g, Display.money(line.amountMinor(), line.currency()), Fonts.BOLD.deriveFont(17f), W - M - 18, y + 40);
                y += ROW;
            }
        } finally { g.dispose(); }
        return image;
    }

    /** Footer on every page; totals and notes on the last page starting at {@code y}. */
    private static void finish(BufferedImage image, Quote quote, boolean last, int page, int pages, int y) {
        var g = graphics(image);
        try {
            if (last) {
                int top = y + 30;
                long pieces = quote.lines().stream().mapToLong(Line::quantity).sum();
                g.setColor(GREY); text(g, Display.number(pieces) + " pieces in " + quote.lines().size() + " line(s)", Fonts.REGULAR.deriveFont(17f), M, top + 30);
                int ty = top + 30;
                for (var total : quote.totals().entrySet()) {
                    var amountFont = Fonts.EXTRABOLD.deriveFont(30f); String amount = Display.money(total.getValue(), total.getKey());
                    g.setColor(NAVY); right(g, amount, amountFont, W - M, ty + 4);
                    int amountWidth = g.getFontMetrics(usable(amountFont, amount)).stringWidth(amount);
                    g.setColor(GREY); right(g, "Total " + total.getKey(), Fonts.REGULAR.deriveFont(18f), W - M - amountWidth - 18, ty);
                    ty += 50;
                }
                if (quote.totalBaseMinor() != null && !(quote.totals().size() == 1 && quote.totals().containsKey("TRY"))) {
                    g.setColor(INK); right(g, "≈ " + Display.lira(quote.totalBaseMinor()), Fonts.BOLD.deriveFont(20f), W - M, ty);
                    ty += 30;
                }
                if (quote.ratesNote() != null) { g.setColor(GREY); right(g, quote.ratesNote(), Fonts.REGULAR.deriveFont(15f), W - M, ty); ty += 30; }
                g.setPaint(new GradientPaint(M, ty + 10, BLUE, W - M, ty + 10, GREEN)); g.fillRect(M, ty + 10, W - 2 * M, 3);
                int ny = ty + 50;
                g.setColor(GREY);
                for (var note : quote.notes()) { text(g, "•  " + note, Fonts.REGULAR.deriveFont(16f), M, ny); ny += 28; }
            }
            g.setColor(LINE); g.fillRect(M, H - 90, W - 2 * M, 1);
            g.setColor(GREY); var foot = Fonts.REGULAR.deriveFont(14f);
            text(g, "Prepared with REGULON", foot, M, H - 58);
            right(g, "Page " + page + " / " + pages, foot, W - M, H - 58);
        } finally { g.dispose(); }
    }

    private static Graphics2D graphics(BufferedImage image) {
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        return g;
    }

    /** The brand font when it has every glyph, otherwise the platform sans-serif of the same style and size. */
    private static Font usable(Font font, String text) {
        return font.canDisplayUpTo(text) == -1 ? font : new Font(Font.SANS_SERIF, font.getStyle() | (font.getFontName().contains("Bold") ? Font.BOLD : 0), font.getSize());
    }

    private static void text(Graphics2D g, String text, Font font, int x, int y) { g.setFont(usable(font, text)); g.drawString(text, x, y); }

    private static void right(Graphics2D g, String text, Font font, int x, int y) {
        var f = usable(font, text); g.setFont(f); g.drawString(text, x - g.getFontMetrics(f).stringWidth(text), y);
    }

    /** Splits "S 120 · M 160 · …" into at most two lines at the separators. */
    private static List<String> wrap(Graphics2D g, String text, Font font, int width) {
        var metrics = g.getFontMetrics(usable(font, text));
        if (metrics.stringWidth(text) <= width) return List.of(text);
        var parts = text.split(" · ");
        var first = new StringBuilder();
        int i = 0;
        for (; i < parts.length; i++) {
            String next = first.isEmpty() ? parts[i] : first + " · " + parts[i];
            if (metrics.stringWidth(next) > width && !first.isEmpty()) break;
            first.setLength(0); first.append(next);
        }
        return i >= parts.length ? List.of(first.toString()) : List.of(first.toString(), String.join(" · ", java.util.Arrays.copyOfRange(parts, i, parts.length)));
    }

    private static String clip(Graphics2D g, String text, Font font, int width) {
        var metrics = g.getFontMetrics(usable(font, text));
        if (metrics.stringWidth(text) <= width) return text;
        var result = new StringBuilder(text);
        while (result.length() > 1 && metrics.stringWidth(result + "…") > width) result.setLength(result.length() - 1);
        return result + "…";
    }

    /** Plus Jakarta Sans from the application resources, with a sans-serif fallback. */
    private static final class Fonts {
        static final Font REGULAR = load("PlusJakartaSans-Regular.ttf", Font.PLAIN);
        static final Font BOLD = load("PlusJakartaSans-Bold.ttf", Font.BOLD);
        static final Font EXTRABOLD = load("PlusJakartaSans-ExtraBold.ttf", Font.BOLD);

        private static Font load(String file, int fallbackStyle) {
            try (var input = QuotationPdf.class.getResourceAsStream("fonts/" + file)) {
                if (input != null) return Font.createFont(Font.TRUETYPE_FONT, input).deriveFont(16f);
            } catch (IOException | FontFormatException ignored) { /* fall back below */ }
            return new Font(Font.SANS_SERIF, fallbackStyle, 16);
        }
    }
}
