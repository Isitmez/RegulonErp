package com.regulon.desktop;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import java.io.IOException;
import java.nio.file.*;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/** Optional local photo sidecars. Backend product identity and migrations stay unchanged. */
final class ProductImages {
    private final Path directory;
    private final Map<Long, Image> cache = new HashMap<>();
    private static final class Sample {
        private static final Image IMAGE = new Image(ProductImages.class.getResource("images/sample-tshirt.png").toExternalForm(), 420, 480, true, true);
    }
    private final com.regulon.products.application.ProductServiceApi products;
    private final com.regulon.security.domain.Session session;
    ProductImages(DatabaseConfig workspace) { directory = workspaceDirectory(workspace); products = null; session = null; }
    ProductImages(com.regulon.products.application.ProductServiceApi products, com.regulon.security.domain.Session session) {
        this.products = products; this.session = session; directory = null;
    }

    /**
     * Photos of a workspace live on this computer, beside Regulon's other local files: one folder per workspace and,
     * except for the default server, per server address, because every server has its own "regulon" workspace.
     * shortcut: photos follow the address, so a server whose IP changes starts an empty folder; store photos in the database when the team shares them.
     */
    static Path workspaceDirectory(DatabaseConfig workspace) {
        String local = System.getenv("LOCALAPPDATA");
        Path data = local != null && !local.isBlank() ? Path.of(local) : Path.of(System.getProperty("user.home"), ".local", "share");
        String server = workspace.url().equals(DatabaseConfig.DEFAULT_URL) ? ""
                : workspace.describe().replaceFirst("^.* @ ", "@").replaceAll("[^\\p{L}\\p{N}@._-]", "_");
        return data.resolve("Regulon").resolve("desktop-assets").resolve(workspace.schema() + server + ".images");
    }

    Image sample() { return Sample.IMAGE; }
    Node thumbnail(long product, String code, double size) {
        Image image = cache.get(product);
        if (directory != null && image == null && Files.isRegularFile(directory.resolve(product + ".photo"))) {
            try (var stream = Files.newInputStream(directory.resolve(product + ".photo"))) {
                image = new Image(stream, 256, 256, true, true); if (!image.isError()) cache.put(product, image); else image = null;
            } catch (IOException ignored) { /* Missing photo does not prevent business operations. */ }
        }
        boolean example = image == null && "DEMO-TEE".equals(code);
        if (example) image = sample();
        Node content;
        if (image != null) { var view = new ImageView(image); view.setFitWidth(size - 8); view.setFitHeight(size - 8); view.setPreserveRatio(true); content = view; }
        else { var text = new Label("No\nimage"); text.getStyleClass().add("photo-empty"); content = text; }
        var frame = new StackPane(content); frame.setMinSize(size, size); frame.setPrefSize(size, size); frame.setMaxSize(size, size); frame.getStyleClass().add("product-photo");
        Tooltip.install(frame, new Tooltip(example ? "Sample product image" : image == null ? "Add a product photo from Products." : "Product image"));
        if (products != null) {
            java.util.concurrent.CompletableFuture.supplyAsync(() -> products.photo(session, product)).thenAccept(bytes -> {
                if (bytes == null) return;
                var shared = new Image(new java.io.ByteArrayInputStream(bytes), 256, 256, true, true);
                javafx.application.Platform.runLater(() -> {
                    var photo = new ImageView(shared);
                    photo.setFitWidth(size - 8); photo.setFitHeight(size - 8); photo.setPreserveRatio(true);
                    frame.getChildren().setAll(photo);
                });
            });
        }
        return frame;
    }

    void save(long productId, Path source) throws IOException {
        if (productId < 1) throw new IllegalArgumentException("Invalid product.");
        validate(source);
        if (products != null) { products.setPhoto(session, productId, Files.readAllBytes(source)); return; }
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "photo-", ".tmp");
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
            try { Files.move(temporary, directory.resolve(productId + ".photo"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unavailable) { Files.move(temporary, directory.resolve(productId + ".photo"), StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
    static void validate(Path source) throws IOException {
        if (Files.size(source) > 10_000_000) throw new IllegalArgumentException("Image must be at most 10 MB.");
        try (var input = ImageIO.createImageInputStream(source.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Choose a PNG or JPEG image.");
            var reader = readers.next();
            try {
                reader.setInput(input);
                String format = reader.getFormatName();
                if (!(format.equalsIgnoreCase("PNG") || format.equalsIgnoreCase("JPEG")) || reader.getWidth(0) > 4096 || reader.getHeight(0) > 4096)
                    throw new IllegalArgumentException("PNG/JPEG image must be at most 4096 x 4096 pixels.");
                if (reader.read(0) == null) throw new IllegalArgumentException("Cannot read image.");
            } finally { reader.dispose(); }
        }
    }
    void invalidate(long product) { cache.remove(product); }

    /** Photos copied beside a backup file, in {@code desktop-assets/<backup file name>.images}. */
    static Path assetsDirectory(Path backup) {
        Path normalized = backup.toAbsolutePath().normalize();
        return normalized.getParent().resolve("desktop-assets").resolve(normalized.getFileName() + ".images");
    }

    /** Copies this workspace's photos beside a backup file so that a restore can bring them back. */
    void exportTo(Path backup) throws IOException { copyDirectory(directory, assetsDirectory(backup)); }

    /** Brings the photos saved beside a backup file into the restored workspace. */
    static void copyAssets(Path backup, DatabaseConfig restored) throws IOException {
        copyDirectory(assetsDirectory(backup), workspaceDirectory(restored));
    }

    private static void copyDirectory(Path sourceDir, Path targetDir) throws IOException {
        if (!Files.isDirectory(sourceDir)) return;
        Files.createDirectories(targetDir);
        try (var entries = Files.list(sourceDir)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (Files.isRegularFile(entry) && name.endsWith(".photo")) Files.copy(entry, targetDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
