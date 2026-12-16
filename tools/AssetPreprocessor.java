import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.w3c.dom.NodeList;

/**
 * Reusable Java (JDK 17) asset preprocessor for Amadeus System.
 * Converts source artwork from `00 UTILITY/` (kept read-only as archive) into
 * density-independent HD PNG drawables (`app/src/main/res/drawable-nodpi/`)
 * and clean Adaptive + Legacy launcher icons (`app/src/main/res/mipmap-*`).
 */
public class AssetPreprocessor {

    private static final int TARGET_SPRITE_HEIGHT = 1080;
    private static final int TARGET_SPRITE_WIDTH = 604; // Matches 1536x2752 (9:16.125) aspect ratio at 1080px height
    private static final int BG_TARGET_WIDTH = 1080;

    private static final File SOURCE_ROOT = new File("00 UTILITY");
    private static final File SOURCE_EXPRESSIONS = new File(SOURCE_ROOT, "Espressioni Kurisu");
    private static final File RES_DIR = new File("app/src/main/res");
    private static final File DRAWABLE_NODPI_DIR = new File(RES_DIR, "drawable-nodpi");

    public static void main(String[] args) throws Exception {
        if (!SOURCE_ROOT.exists() || !SOURCE_EXPRESSIONS.exists()) {
            throw new IllegalStateException("00 UTILITY directory not found from CWD: " + new File(".").getAbsolutePath());
        }
        if (!DRAWABLE_NODPI_DIR.exists() && !DRAWABLE_NODPI_DIR.mkdirs()) {
            throw new IOException("Cannot create " + DRAWABLE_NODPI_DIR.getAbsolutePath());
        }

        System.out.println("=== Amadeus System Asset Preprocessor (JDK " + System.getProperty("java.version") + ") ===");

        // 1. Launcher & Adaptive Icons from Logo.png
        processLauncherIcons(new File(SOURCE_ROOT, "Logo.png"));

        // 2. Full-screen shared background Backgroud.png -> bg_amadeus.png
        processBackground(new File(SOURCE_ROOT, "Backgroud.png"), new File(DRAWABLE_NODPI_DIR, "bg_amadeus.png"));

        // 3. Header logo & 4 connect/cancel buttons (real alpha verification, neon glow preservation)
        processUiAlphaAsset(new File(SOURCE_ROOT, "Sfondo Amadeus.png"), new File(DRAWABLE_NODPI_DIR, "amadeus_header_logo.png"), false);
        processUiAlphaAsset(new File(SOURCE_ROOT, "connect_unselect.png"), new File(DRAWABLE_NODPI_DIR, "connect_unselect.png"), false);
        processUiAlphaAsset(new File(SOURCE_ROOT, "connect_select.png"), new File(DRAWABLE_NODPI_DIR, "connect_select.png"), true);
        processUiAlphaAsset(new File(SOURCE_ROOT, "cancel_unselect.png"), new File(DRAWABLE_NODPI_DIR, "cancel_unselect.png"), false);
        processUiAlphaAsset(new File(SOURCE_ROOT, "cancel_select.png"), new File(DRAWABLE_NODPI_DIR, "cancel_select.png"), true);

        // 4. 14 Static Kurisu JPGs -> Transparent anti-aliased PNGs (uniform 604x1080)
        Map<String, String> staticMapping = new LinkedHashMap<>();
        staticMapping.put("Kurisu - Ascolta.jpg.jpg", "kurisu_listening.png");
        staticMapping.put("Kurisu - Posa frontale neutra.jpg", "kurisu_front_neutral.png");
        staticMapping.put("Kurisu - Posa a braccia conserte neutra.jpg", "kurisu_crossed_neutral.png");
        staticMapping.put("Kurisu - Attenta - Incuriosita.jpg", "kurisu_curious.png");
        staticMapping.put("Kurisu - Occhi chiusi (seria).jpg", "kurisu_eyes_closed_serious.png");
        staticMapping.put("Kurisu - Occhi chiusi (sorridente).jpg", "kurisu_eyes_closed_smile.png");
        staticMapping.put("Kurisu - Occhiolino sorridente.jpg", "kurisu_wink.png");
        staticMapping.put("Kurisu - Imbarazzata - Arrossita.jpg", "kurisu_blush.png");
        staticMapping.put("Kurisu - Arrabbiata - Irritata.jpg", "kurisu_angry.png");
        staticMapping.put("Kurisu - Annoiata  - Occhi socchiusi.jpg", "kurisu_annoyed.png");
        staticMapping.put("Kurisu - Perplessa - Sguardo piatto.jpg", "kurisu_deadpan.png");
        staticMapping.put("Kurisu - Seria - Decisa.jpg", "kurisu_serious.png");
        staticMapping.put("Kurisu - Stanca - Rassegnata.jpg", "kurisu_tired.png");
        staticMapping.put("Kurisu - Triste - Affranta.jpg", "kurisu_sad.png");

        System.out.println("\n--- Static Kurisu Sprites (14) ---");
        for (Map.Entry<String, String> entry : staticMapping.entrySet()) {
            File src = new File(SOURCE_EXPRESSIONS, entry.getKey());
            if (!src.exists()) {
                throw new IOException("Missing expected source sprite: " + src.getAbsolutePath());
            }
            File dst = new File(DRAWABLE_NODPI_DIR, entry.getValue());
            processStaticKurisuJpg(src, dst);
        }

        // 5. 2 Talking GIFs -> Aligned soft-alpha 8-bit PNG frame sequences (604x1080)
        System.out.println("\n--- Talking Kurisu GIF Sequences (2) ---");
        processTalkingGif(
                new File(SOURCE_EXPRESSIONS, "Kurisu parla neutra.gif"),
                "kurisu_talk_front",
                2.16f
        );
        processTalkingGif(
                new File(SOURCE_EXPRESSIONS, "Kurisu parla a braccia conserte.gif"),
                "kurisu_talk_crossed",
                2.20f
        );

        System.out.println("\n=== Asset preprocessing completed cleanly! ===");
    }

    // =========================================================================
    // 1. Launcher Icons & Adaptive Icon (Realme safe padding)
    // =========================================================================

    private static void processLauncherIcons(File logoFile) throws IOException {
        BufferedImage src = ImageIO.read(logoFile);
        if (src == null) throw new IOException("Cannot read " + logoFile);

        int w = src.getWidth();
        int h = src.getHeight();
        // Locate opaque orange rounded box excluding dark outer shadow margin
        int minX = w, maxX = -1, minY = h, maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = src.getRGB(x, y);
                int a = (p >>> 24) & 0xFF;
                int r = (p >>> 16) & 0xFF;
                int b = p & 0xFF;
                if (a >= 245 && r > 140 && b < 120) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        // Inset by 2px to strip any residual dark anti-aliased outer margin
        int cropX = Math.max(0, minX + 2);
        int cropY = Math.max(0, minY + 2);
        int cropW = Math.max(1, (maxX - 1) - cropX);
        int cropH = Math.max(1, (maxY - 1) - cropY);
        BufferedImage croppedSquare = src.getSubimage(cropX, cropY, cropW, cropH);

        // Extract crisp white Amadeus foreground glyph using blue channel luminance matte
        BufferedImage glyph = extractAmadeusForegroundGlyph(croppedSquare);

        // Create adaptive icon XMLs
        File anydpiDir = new File(RES_DIR, "mipmap-anydpi-v26");
        if (!anydpiDir.exists()) anydpiDir.mkdirs();

        String adaptiveXml =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                "    <background android:drawable=\"@drawable/ic_launcher_background\" />\n" +
                "    <foreground android:drawable=\"@mipmap/ic_launcher_foreground\" />\n" +
                "</adaptive-icon>\n";
        Files.write(new File(anydpiDir, "ic_launcher.xml").toPath(), adaptiveXml.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(anydpiDir, "ic_launcher_round.xml").toPath(), adaptiveXml.getBytes(StandardCharsets.UTF_8));

        File drawableDir = new File(RES_DIR, "drawable");
        if (!drawableDir.exists()) drawableDir.mkdirs();
        String bgXml =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" android:shape=\"rectangle\">\n" +
                "    <gradient\n" +
                "        android:angle=\"315\"\n" +
                "        android:startColor=\"#FFEE8800\"\n" +
                "        android:centerColor=\"#FFE07400\"\n" +
                "        android:endColor=\"#FFC85E00\" />\n" +
                "</shape>\n";
        Files.write(new File(drawableDir, "ic_launcher_background.xml").toPath(), bgXml.getBytes(StandardCharsets.UTF_8));

        Map<String, Integer> legacySizes = new LinkedHashMap<>();
        legacySizes.put("mipmap-mdpi", 48);
        legacySizes.put("mipmap-hdpi", 72);
        legacySizes.put("mipmap-xhdpi", 96);
        legacySizes.put("mipmap-xxhdpi", 144);
        legacySizes.put("mipmap-xxxhdpi", 192);

        Map<String, Integer> adaptiveSizes = new LinkedHashMap<>();
        adaptiveSizes.put("mipmap-mdpi", 108);
        adaptiveSizes.put("mipmap-hdpi", 162);
        adaptiveSizes.put("mipmap-xhdpi", 216);
        adaptiveSizes.put("mipmap-xxhdpi", 324);
        adaptiveSizes.put("mipmap-xxxhdpi", 432);

        for (Map.Entry<String, Integer> entry : legacySizes.entrySet()) {
            File mipmapDir = new File(RES_DIR, entry.getKey());
            if (!mipmapDir.exists()) mipmapDir.mkdirs();
            int size = entry.getValue();

            // Legacy ic_launcher.png: clean gradient rounded orange icon with safe margin (~7%) + crisp white glyph
            BufferedImage legacy = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = legacy.createGraphics();
            configureHqHints(g);
            int pad = Math.max(2, Math.round(size * 0.07f));
            int inner = size - pad * 2;
            float arc = inner * 0.20f;
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(pad, pad, inner, inner, arc, arc);
            g.setPaint(new GradientPaint(pad, pad, new Color(0xEE, 0x88, 0x00),
                    pad + inner, pad + inner, new Color(0xC8, 0x5E, 0x00)));
            g.fill(rr);
            int glyphW = Math.round(inner * 0.84f);
            int glyphH = Math.round(glyphW * (glyph.getHeight() / (float) glyph.getWidth()));
            g.drawImage(glyph, (size - glyphW) / 2, (size - glyphH) / 2, glyphW, glyphH, null);
            g.dispose();
            ImageIO.write(legacy, "png", new File(mipmapDir, "ic_launcher.png"));

            // Legacy ic_launcher_round.png: circular gradient icon + safe-padded white glyph
            BufferedImage round = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D gr = round.createGraphics();
            configureHqHints(gr);
            int rPad = Math.max(2, Math.round(size * 0.05f));
            int rDiam = size - rPad * 2;
            Ellipse2D.Float circle = new Ellipse2D.Float(rPad, rPad, rDiam, rDiam);
            gr.setPaint(new GradientPaint(rPad, rPad, new Color(0xEE, 0x88, 0x00),
                    rPad + rDiam, rPad + rDiam, new Color(0xC8, 0x5E, 0x00)));
            gr.fill(circle);
            int rGlyphW = Math.round(rDiam * 0.78f);
            int rGlyphH = Math.round(rGlyphW * (glyph.getHeight() / (float) glyph.getWidth()));
            gr.drawImage(glyph, (size - rGlyphW) / 2, (size - rGlyphH) / 2, rGlyphW, rGlyphH, null);
            gr.dispose();
            ImageIO.write(round, "png", new File(mipmapDir, "ic_launcher_round.png"));

            // Adaptive ic_launcher_foreground.png (108dp scaled, glyph safely centered inside 60% safe zone)
            int aSize = adaptiveSizes.get(entry.getKey());
            BufferedImage fg = new BufferedImage(aSize, aSize, BufferedImage.TYPE_INT_ARGB);
            Graphics2D gf = fg.createGraphics();
            configureHqHints(gf);
            int targetW = Math.round(aSize * 0.58f);
            int targetH = Math.round(targetW * (glyph.getHeight() / (float) glyph.getWidth()));
            int gx = (aSize - targetW) / 2;
            int gy = (aSize - targetH) / 2;
            gf.drawImage(glyph, gx, gy, targetW, targetH, null);
            gf.dispose();
            ImageIO.write(fg, "png", new File(mipmapDir, "ic_launcher_foreground.png"));
        }

        System.out.printf("Launcher icons generated from Logo.png (cropped orange box=[%d,%d %dx%d], glyph=%dx%d)%n",
                cropX, cropY, cropW, cropH, glyph.getWidth(), glyph.getHeight());
    }

    private static BufferedImage extractAmadeusForegroundGlyph(BufferedImage square) {
        int w = square.getWidth();
        int h = square.getHeight();
        int minX = w, maxX = -1, minY = h, maxY = -1;
        BufferedImage full = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = square.getRGB(x, y);
                int r = (p >>> 16) & 0xFF;
                int g = (p >>> 8) & 0xFF;
                int b = p & 0xFF;
                // On pure orange (#EE8800 -> #C85E00), blue is ~0. On white Amadeus logo, blue rises up to 255.
                int alpha = Math.min(255, Math.max(0, Math.round((b - 10) * 255f / 230f)));
                if (r > 210 && g > 210 && b > 210) alpha = 255;
                if (alpha > 8) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                    full.setRGB(x, y, (alpha << 24) | 0x00FFFFFF);
                } else {
                    full.setRGB(x, y, 0x00000000);
                }
            }
        }
        int pad = 4;
        int x0 = Math.max(0, minX - pad);
        int y0 = Math.max(0, minY - pad);
        int x1 = Math.min(w - 1, maxX + pad);
        int y1 = Math.min(h - 1, maxY + pad);
        return full.getSubimage(x0, y0, x1 - x0 + 1, y1 - y0 + 1);
    }

    // =========================================================================
    // 2. Background & UI Alpha Verification
    // =========================================================================

    private static void processBackground(File srcFile, File dstFile) throws IOException {
        BufferedImage src = ImageIO.read(srcFile);
        if (src == null) throw new IOException("Cannot read " + srcFile);
        int targetW = BG_TARGET_WIDTH;
        int targetH = Math.round(src.getHeight() * (targetW / (float) src.getWidth()));
        BufferedImage scaled = scaleHighQuality(src, targetW, targetH, false);
        ImageIO.write(scaled, "png", dstFile);
        System.out.printf("Background: %s (%dx%d) -> %s (%dx%d, %d KB)%n",
                srcFile.getName(), src.getWidth(), src.getHeight(),
                dstFile.getName(), targetW, targetH, dstFile.length() / 1024);
    }

    private static void processUiAlphaAsset(File srcFile, File dstFile, boolean expectOpaqueInterior) throws IOException {
        BufferedImage src = ImageIO.read(srcFile);
        if (src == null) throw new IOException("Cannot read " + srcFile);
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);

        int minAlpha = 255, maxAlpha = 0, transparentCount = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = src.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                if (a < minAlpha) minAlpha = a;
                if (a > maxAlpha) maxAlpha = a;
                if (a == 0) transparentCount++;
                out.setRGB(x, y, argb);
            }
        }

        // Fallback if any UI asset had no real alpha (opaque black/white corners)
        if (minAlpha == 255) {
            out = removeBorderBackgroundPreservingGlow(out);
            transparentCount = countTransparentPixels(out);
            minAlpha = 0;
        }

        int centerArgb = out.getRGB(w / 2, h / 2);
        int centerAlpha = (centerArgb >>> 24) & 0xFF;
        ImageIO.write(out, "png", dstFile);
        System.out.printf("UI Asset: %-22s %dx%d | alpha=[%d..%d] transparent=%.1f%% | center=#%08X (expectOpaque=%b, centerAlpha=%d)%n",
                dstFile.getName(), w, h, minAlpha, maxAlpha,
                (transparentCount * 100.0) / (w * h), centerArgb, expectOpaqueInterior, centerAlpha);
    }

    private static BufferedImage removeBorderBackgroundPreservingGlow(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        int corner = src.getRGB(0, 0);
        int cr = (corner >>> 16) & 0xFF, cg = (corner >>> 8) & 0xFF, cb = corner & 0xFF;
        boolean darkBg = Math.max(cr, Math.max(cg, cb)) < 40;
        boolean lightBg = Math.min(cr, Math.min(cg, cb)) > 225;
        if (!darkBg && !lightBg) return src;

        boolean[] bg = new boolean[w * h];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int x = 0; x < w; x++) {
            seedColor(src, x, 0, cr, cg, cb, 28, bg, q);
            seedColor(src, x, h - 1, cr, cg, cb, 28, bg, q);
        }
        for (int y = 0; y < h; y++) {
            seedColor(src, 0, y, cr, cg, cb, 28, bg, q);
            seedColor(src, w - 1, y, cr, cg, cb, 28, bg, q);
        }
        while (!q.isEmpty()) {
            int cur = q.poll();
            int cx = cur % w, cy = cur / w;
            if (cx > 0) seedColor(src, cx - 1, cy, cr, cg, cb, 28, bg, q);
            if (cx + 1 < w) seedColor(src, cx + 1, cy, cr, cg, cb, 28, bg, q);
            if (cy > 0) seedColor(src, cx, cy - 1, cr, cg, cb, 28, bg, q);
            if (cy + 1 < h) seedColor(src, cx, cy + 1, cr, cg, cb, 28, bg, q);
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                out.setRGB(x, y, bg[idx] ? 0x00000000 : src.getRGB(x, y));
            }
        }
        return out;
    }

    private static void seedColor(BufferedImage img, int x, int y, int br, int bgc, int bb, int tol, boolean[] mask, ArrayDeque<Integer> q) {
        int w = img.getWidth();
        int idx = y * w + x;
        if (mask[idx]) return;
        int p = img.getRGB(x, y);
        int r = (p >>> 16) & 0xFF, g = (p >>> 8) & 0xFF, b = p & 0xFF;
        if (Math.abs(r - br) <= tol && Math.abs(g - bgc) <= tol && Math.abs(b - bb) <= tol) {
            mask[idx] = true;
            q.add(idx);
        }
    }

    // =========================================================================
    // 3. Static Kurisu JPGs -> Soft-Anti-Aliased Flood-Fill PNGs (604x1080)
    // =========================================================================

    private static void processStaticKurisuJpg(File srcFile, File dstFile) throws IOException {
        BufferedImage src = ImageIO.read(srcFile);
        if (src == null) throw new IOException("Cannot read " + srcFile);

        BufferedImage matted = floodFillBlackBackgroundWithSoftEdges(src, 22, 16);
        BufferedImage scaled = scaleHighQuality(matted, TARGET_SPRITE_WIDTH, TARGET_SPRITE_HEIGHT, true);
        ImageIO.write(scaled, "png", dstFile);
        System.out.printf("  %-42s -> %-32s (%dx%d, %d KB)%n",
                srcFile.getName(), dstFile.getName(),
                scaled.getWidth(), scaled.getHeight(), dstFile.length() / 1024);
    }

    // =========================================================================
    // 4. Talking GIFs -> Cropped, Matted, Head-Aligned 8-bit Soft-Alpha PNGs
    // =========================================================================

    private static void processTalkingGif(File gifFile, String outputPrefix, float headAlignmentScale) throws IOException {
        List<BufferedImage> rawFrames = extractGifFrames(gifFile);
        if (rawFrames.isEmpty()) throw new IOException("No frames extracted from " + gifFile);

        // Compute uniform figure crop box across ALL frames (strips lateral black bars cleanly)
        int srcW = rawFrames.get(0).getWidth();
        int srcH = rawFrames.get(0).getHeight();
        int minX = srcW, maxX = -1, minY = srcH, maxY = -1;
        for (BufferedImage frame : rawFrames) {
            for (int y = 0; y < srcH; y++) {
                for (int x = 0; x < srcW; x++) {
                    int p = frame.getRGB(x, y);
                    int a = (p >>> 24) & 0xFF;
                    int lum = maxChannel(p);
                    if (a > 128 && lum > 22) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
        }
        // Keep full vertical span from top (y=0) to bottom (srcH) so head top aligns with static sprites
        int cropX = Math.max(0, minX - 2);
        int cropW = Math.min(srcW - cropX, (maxX - minX + 1) + 4);
        int cropH = srcH;

        int scaledW = Math.round(cropW * headAlignmentScale);
        int scaledH = Math.round(cropH * headAlignmentScale);
        int offsetX = (TARGET_SPRITE_WIDTH - scaledW) / 2;
        int offsetY = 0; // Head top aligned at y = 0 identically to static 604x1080 sprites

        for (int i = 0; i < rawFrames.size(); i++) {
            BufferedImage cropped = rawFrames.get(i).getSubimage(cropX, 0, cropW, cropH);
            // Flood-fill outer black background + soft AA edges (higher tolerance 26 for GIF 256-color noise)
            BufferedImage matted = floodFillBlackBackgroundWithSoftEdges(cropped, 26, 14);
            BufferedImage scaled = scaleHighQuality(matted, scaledW, scaledH, true);

            // Composite onto canonical 604x1080 portrait canvas with smooth alpha feathering on edges
            // and a clean bottom-edge feather so it blends smoothly behind the subtitle bar.
            BufferedImage canvas = new BufferedImage(TARGET_SPRITE_WIDTH, TARGET_SPRITE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = canvas.createGraphics();
            configureHqHints(g);
            g.drawImage(scaled, offsetX, offsetY, null);
            g.dispose();

            smoothUpscaledAlphaEdges(canvas, scaledH);
            fadeBottomAlpha(canvas, scaledH, 56);

            String filename = String.format(Locale.US, "%s_%02d.png", outputPrefix, i + 1);
            ImageIO.write(canvas, "png", new File(DRAWABLE_NODPI_DIR, filename));
        }

        System.out.printf("  %-36s -> %s_01..%02d.png | cropped=%dx%d -> aligned=%dx%d on %dx%d (offsetX=%d)%n",
                gifFile.getName(), outputPrefix, rawFrames.size(),
                cropW, cropH, scaledW, scaledH, TARGET_SPRITE_WIDTH, TARGET_SPRITE_HEIGHT, offsetX);
    }

    /**
     * Applies a targeted 3x3 Gaussian-like alpha feather ONLY on silhouette edge pixels
     * (where alpha is partial or adjacent to alpha==0), eliminating GIF 1-bit jagged staircases.
     */
    private static void smoothUpscaledAlphaEdges(BufferedImage img, int maxY) {
        int w = img.getWidth();
        int h = Math.min(img.getHeight(), maxY);
        int[] origAlpha = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                origAlpha[y * w + x] = (img.getRGB(x, y) >>> 24) & 0xFF;
            }
        }
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int idx = y * w + x;
                int a = origAlpha[idx];
                if (a == 0) continue;
                boolean nearTransparent =
                        origAlpha[idx - 1] < 240 || origAlpha[idx + 1] < 240 ||
                        origAlpha[idx - w] < 240 || origAlpha[idx + w] < 240;
                if (nearTransparent) {
                    int weighted =
                            origAlpha[idx - w - 1] + 2 * origAlpha[idx - w] + origAlpha[idx - w + 1] +
                            2 * origAlpha[idx - 1] + 4 * a + 2 * origAlpha[idx + 1] +
                            origAlpha[idx + w - 1] + 2 * origAlpha[idx + w] + origAlpha[idx + w + 1];
                    int smoothed = Math.min(255, Math.max(0, weighted / 16));
                    int rgb = img.getRGB(x, y) & 0x00FFFFFF;
                    img.setRGB(x, y, (smoothed << 24) | rgb);
                }
            }
        }
    }

    /**
     * Softly fades the bottom [fadeHeight] px of the talking sequence frame so there is no
     * harsh horizontal line behind the semi-transparent subtitle panel.
     */
    private static void fadeBottomAlpha(BufferedImage canvas, int contentBottomY, int fadeHeight) {
        int w = canvas.getWidth();
        int h = Math.min(canvas.getHeight(), contentBottomY);
        int startY = Math.max(0, h - fadeHeight);
        for (int y = startY; y < h; y++) {
            float t = (y - startY) / (float) Math.max(1, fadeHeight);
            float factor = 1f - (t * t);
            for (int x = 0; x < w; x++) {
                int p = canvas.getRGB(x, y);
                int a = (p >>> 24) & 0xFF;
                if (a > 0) {
                    int newA = Math.round(a * factor);
                    canvas.setRGB(x, y, (newA << 24) | (p & 0x00FFFFFF));
                }
            }
        }
    }

    private static List<BufferedImage> extractGifFrames(File gifFile) throws IOException {
        List<BufferedImage> frames = new ArrayList<>();
        try (ImageInputStream iis = ImageIO.createImageInputStream(gifFile)) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) throw new IOException("No GIF ImageReader available");
            ImageReader reader = readers.next();
            reader.setInput(iis, false);

            int numFrames = reader.getNumImages(true);
            int canvasW = 0, canvasH = 0;
            IIOMetadata streamMeta = reader.getStreamMetadata();
            if (streamMeta != null) {
                IIOMetadataNode root = (IIOMetadataNode) streamMeta.getAsTree("javax_imageio_gif_stream_1.0");
                NodeList lsd = root.getElementsByTagName("LogicalScreenDescriptor");
                if (lsd.getLength() > 0) {
                    IIOMetadataNode n = (IIOMetadataNode) lsd.item(0);
                    canvasW = Integer.parseInt(n.getAttribute("logicalScreenWidth"));
                    canvasH = Integer.parseInt(n.getAttribute("logicalScreenHeight"));
                }
            }

            BufferedImage first = reader.read(0);
            if (canvasW <= 0) canvasW = first.getWidth();
            if (canvasH <= 0) canvasH = first.getHeight();

            BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = canvas.createGraphics();
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, canvasW, canvasH);

            for (int i = 0; i < numFrames; i++) {
                BufferedImage raw = (i == 0) ? first : reader.read(i);
                IIOMetadata meta = reader.getImageMetadata(i);
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree("javax_imageio_gif_image_1.0");
                IIOMetadataNode desc = (IIOMetadataNode) root.getElementsByTagName("ImageDescriptor").item(0);
                int left = Integer.parseInt(desc.getAttribute("imageLeftPosition"));
                int top = Integer.parseInt(desc.getAttribute("imageTopPosition"));
                IIOMetadataNode gce = (IIOMetadataNode) root.getElementsByTagName("GraphicControlExtension").item(0);
                String disposal = gce.getAttribute("disposalMethod");

                BufferedImage backup = null;
                if ("restoreToPrevious".equals(disposal)) {
                    backup = copyArgb(canvas);
                }

                g.drawImage(raw, left, top, null);
                frames.add(copyArgb(canvas));

                if ("restoreToBackgroundColor".equals(disposal)) {
                    g.setColor(Color.BLACK);
                    g.fillRect(left, top, raw.getWidth(), raw.getHeight());
                } else if (backup != null) {
                    g.setComposite(AlphaComposite.Src);
                    g.drawImage(backup, 0, 0, null);
                    g.setComposite(AlphaComposite.SrcOver);
                }
            }
            g.dispose();
            reader.dispose();
        }
        return frames;
    }

    // =========================================================================
    // Core Flood-Fill + Soft Anti-Aliasing Edge Matting
    // =========================================================================

    private static BufferedImage floodFillBlackBackgroundWithSoftEdges(
            BufferedImage src,
            int bgLumThreshold,
            int bgChromaThreshold
    ) {
        int w = src.getWidth();
        int h = src.getHeight();
        boolean[] bgMask = new boolean[w * h];
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for (int x = 0; x < w; x++) {
            trySeedBlack(src, x, 0, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
            trySeedBlack(src, x, h - 1, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
        }
        for (int y = 0; y < h; y++) {
            trySeedBlack(src, 0, y, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
            trySeedBlack(src, w - 1, y, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
        }

        while (!queue.isEmpty()) {
            int cur = queue.poll();
            int cx = cur % w;
            int cy = cur / w;
            if (cx > 0) trySeedBlack(src, cx - 1, cy, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
            if (cx + 1 < w) trySeedBlack(src, cx + 1, cy, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
            if (cy > 0) trySeedBlack(src, cx, cy - 1, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
            if (cy + 1 < h) trySeedBlack(src, cx, cy + 1, w, bgLumThreshold, bgChromaThreshold, bgMask, queue);
        }

        // Compute boundary distance (1 = directly touches background, 2 = 2px away)
        int[] dist = new int[w * h];
        for (int i = 0; i < dist.length; i++) dist[i] = bgMask[i] ? 0 : 99;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (bgMask[idx]) continue;
                if (hasNeighborZero(bgMask, x, y, w, h)) {
                    dist[idx] = 1;
                }
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (dist[idx] != 99) continue;
                if (hasNeighborDist1(dist, x, y, w, h)) {
                    dist[idx] = 2;
                }
            }
        }

        // Compute soft 8-bit alpha & gentle feathering on boundary pixels
        int[] alphaMap = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (bgMask[idx]) {
                    alphaMap[idx] = 0;
                    continue;
                }
                int p = src.getRGB(x, y);
                int lum = maxChannel(p);
                int chroma = chromaChannel(p);

                if (dist[idx] == 1) {
                    if (lum <= bgLumThreshold + 24 && chroma <= bgChromaThreshold + 12) {
                        float t = (lum - bgLumThreshold * 0.7f) / 28f;
                        alphaMap[idx] = Math.min(255, Math.max(40, Math.round(t * 255f)));
                    } else {
                        alphaMap[idx] = 215; // Crisp anti-aliased silhouette edge
                    }
                } else if (dist[idx] == 2 && lum <= bgLumThreshold + 14 && chroma <= bgChromaThreshold + 10) {
                    alphaMap[idx] = 235;
                } else {
                    alphaMap[idx] = 255;
                }
            }
        }

        // 3x3 smoothing ONLY on border pixels (dist == 1) for soft anti-aliasing
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (bgMask[idx]) {
                    out.setRGB(x, y, 0x00000000);
                    continue;
                }
                int p = src.getRGB(x, y);
                int a = alphaMap[idx];
                if (dist[idx] == 1) {
                    int sumA = 0, count = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        int ny = y + dy;
                        if (ny < 0 || ny >= h) continue;
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = x + dx;
                            if (nx < 0 || nx >= w) continue;
                            sumA += alphaMap[ny * w + nx];
                            count++;
                        }
                    }
                    a = Math.max(a / 2, sumA / Math.max(1, count));
                }
                out.setRGB(x, y, (a << 24) | (p & 0x00FFFFFF));
            }
        }
        return out;
    }

    private static void trySeedBlack(
            BufferedImage img,
            int x,
            int y,
            int w,
            int lumThresh,
            int chromaThresh,
            boolean[] bgMask,
            ArrayDeque<Integer> q
    ) {
        int idx = y * w + x;
        if (bgMask[idx]) return;
        int p = img.getRGB(x, y);
        if (maxChannel(p) <= lumThresh && chromaChannel(p) <= chromaThresh) {
            bgMask[idx] = true;
            q.add(idx);
        }
    }

    private static boolean hasNeighborZero(boolean[] bgMask, int x, int y, int w, int h) {
        if (x > 0 && bgMask[y * w + (x - 1)]) return true;
        if (x + 1 < w && bgMask[y * w + (x + 1)]) return true;
        if (y > 0 && bgMask[(y - 1) * w + x]) return true;
        if (y + 1 < h && bgMask[(y + 1) * w + x]) return true;
        return false;
    }

    private static boolean hasNeighborDist1(int[] dist, int x, int y, int w, int h) {
        if (x > 0 && dist[y * w + (x - 1)] == 1) return true;
        if (x + 1 < w && dist[y * w + (x + 1)] == 1) return true;
        if (y > 0 && dist[(y - 1) * w + x] == 1) return true;
        if (y + 1 < h && dist[(y + 1) * w + x] == 1) return true;
        return false;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static BufferedImage scaleHighQuality(BufferedImage src, int targetW, int targetH, boolean withAlpha) {
        int workType = withAlpha ? BufferedImage.TYPE_INT_ARGB_PRE : BufferedImage.TYPE_INT_RGB;
        BufferedImage current = new BufferedImage(src.getWidth(), src.getHeight(), workType);
        Graphics2D gInit = current.createGraphics();
        gInit.drawImage(src, 0, 0, null);
        gInit.dispose();

        // Multi-step halving when downscaling > 2x avoids aliasing
        int curW = src.getWidth();
        int curH = src.getHeight();
        while (curW / 2 >= targetW && curH / 2 >= targetH) {
            curW /= 2;
            curH /= 2;
            BufferedImage step = new BufferedImage(curW, curH, workType);
            Graphics2D gs = step.createGraphics();
            configureHqHints(gs);
            gs.drawImage(current, 0, 0, curW, curH, null);
            gs.dispose();
            current = step;
        }

        BufferedImage finalWork = new BufferedImage(targetW, targetH, workType);
        Graphics2D gf = finalWork.createGraphics();
        configureHqHints(gf);
        gf.drawImage(current, 0, 0, targetW, targetH, null);
        gf.dispose();

        if (!withAlpha) return finalWork;
        BufferedImage nonPre = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D go = nonPre.createGraphics();
        go.drawImage(finalWork, 0, 0, null);
        go.dispose();
        return nonPre;
    }

    private static void configureHqHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    }

    private static BufferedImage copyArgb(BufferedImage src) {
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static int maxChannel(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Math.max(r, Math.max(g, b));
    }

    private static int chromaChannel(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    private static int countTransparentPixels(BufferedImage img) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (((img.getRGB(x, y) >>> 24) & 0xFF) == 0) count++;
            }
        }
        return count;
    }
}
