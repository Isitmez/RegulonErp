package com.regulon.desktop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class DesktopFormattingAndAssetsTest {

    @TempDir
    Path tempDir;

    @Test
    void displayFormatsTryCurrencyQuantitiesTimestampsAndAuditLabels() {
        // Item 1.1: TRY currency symbol with English number formatting
        assertEquals("₺0.00", Display.money(0));
        assertEquals("₺1,234.56", Display.money(123_456));

        assertEquals("1,500", Display.number(1_500));
        assertEquals("1.5", Display.quantity(1_500));
        assertEquals("12", Display.quantity(12_000));

        // Item 2.4 & 3.3: stock movement kinds and security audit labels
        assertEquals("Reservation", Display.stockKind("RESERVE"));
        assertEquals("Reserved consumption", Display.stockKind("RESERVATION_CONSUMPTION"));
        assertEquals("Password reset / unlocked", Display.audit("PASSWORD_RESET"));
        assertEquals("Password changed", Display.audit("PASSWORD_CHANGED"));
        assertEquals("Account locked", Display.audit("ACCOUNT_LOCKED"));

        // UTC -> Europe/Istanbul (+03:00)
        assertEquals("18.11.2026 13:30", Display.time("2026-11-18T10:30:00Z"));
    }

    @Test
    void productImagesValidatesSavesExportsAndCopiesSidecarPhotosOnBackupAndRestore() throws Exception {
        Path sourcePng = tempDir.resolve("sample.png");
        var img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", sourcePng.toFile());

        assertDoesNotThrow(() -> ProductImages.validate(sourcePng));

        Path workspaceDb = tempDir.resolve("workspace.db");
        var images = new ProductImages(workspaceDb);
        images.save(42L, sourcePng);

        Path savedPhoto = ProductImages.assetsDirectory(workspaceDb).resolve("42.photo");
        assertTrue(Files.isRegularFile(savedPhoto));

        // Item 4.2: Export photos alongside backup database
        Path backupDb = tempDir.resolve("backups").resolve("backup-01.db");
        images.exportTo(backupDb);
        Path backedUpPhoto = ProductImages.assetsDirectory(backupDb).resolve("42.photo");
        assertTrue(Files.isRegularFile(backedUpPhoto));

        // Item 4.1 & 4.2: Copy photos when restoring backup to a new database
        Path restoredDb = tempDir.resolve("restored").resolve("restored-01.db");
        ProductImages.copyAssets(backupDb, restoredDb);
        Path restoredPhoto = ProductImages.assetsDirectory(restoredDb).resolve("42.photo");
        assertTrue(Files.isRegularFile(restoredPhoto));
        assertEquals(Files.size(savedPhoto), Files.size(restoredPhoto));
    }

    @Test
    void reportExportWritesValidXlsxAndMultiPagePdfFiles() throws Exception {
        List<List<String>> rows = List.of(
                List.of("Order", "Customer", "Amount TRY"),
                List.of("#1 · DEMO-SO-500", "Müşteri A.Ş. & Co.", "₺1,234.56")
        );

        Path xlsxFile = tempDir.resolve("report.xlsx");
        ReportExport.xlsx(xlsxFile, rows);
        assertTrue(Files.isRegularFile(xlsxFile));
        try (var zip = new ZipFile(xlsxFile.toFile())) {
            var sheetEntry = zip.getEntry("xl/worksheets/sheet1.xml");
            assertNotNull(sheetEntry);
            String xml = new String(zip.getInputStream(sheetEntry).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(xml.contains("Müşteri A.Ş. &amp; Co."));
            assertTrue(xml.contains("₺1,234.56"));
        }

        Path pdfFile = tempDir.resolve("report.pdf");
        ReportExport.pdf(pdfFile, rows);
        assertTrue(Files.isRegularFile(pdfFile));
        byte[] pdfBytes = Files.readAllBytes(pdfFile);
        String header = new String(pdfBytes, 0, 8, StandardCharsets.US_ASCII);
        assertTrue(header.startsWith("%PDF-1.4"));
    }
}
