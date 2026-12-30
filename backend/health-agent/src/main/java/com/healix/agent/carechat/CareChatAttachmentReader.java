package com.healix.agent.carechat;

import com.healix.agent.llm.LlmClient.VisionImage;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

/** 把沟通附件整理成模型能读的形式：大图缩小，PDF 取文字层，扫描件转成图片。 */
final class CareChatAttachmentReader {

    static final int MAX_TEXT_PAGES = 15;
    static final int MAX_SCAN_PAGES = 4;
    static final int MAX_TEXT_CHARS = 12000;

    private static final int KEEP_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SIDE = 2400;
    private static final int SCAN_SIDE = 1800;
    private static final long MAX_PIXELS = 120_000_000L;
    private static final int MIN_TEXT_CHARS = 30;

    /** 限制同时解析的 PDF 数量，控制内存占用。 */
    private static final Semaphore PDF_SLOTS = new Semaphore(2);

    private CareChatAttachmentReader() {}

    /** text 与 pages 二选一。 */
    record Pdf(String text, List<VisionImage> pages, int totalPages, int readPages, boolean truncated) {}

    static final class UnreadableException extends Exception {
        UnreadableException(String notice) {
            super(notice);
        }
    }

    /** 小图原样送出；大图缩小并转正。无法解码时原样交给模型。 */
    static VisionImage image(byte[] body, String mime) throws UnreadableException {
        VisionImage original = new VisionImage(Base64.getEncoder().encodeToString(body), mime);
        if (body.length <= KEEP_BYTES || "image/webp".equals(mime)) {
            return original;
        }
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(body))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return original;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if ((long) w * h > MAX_PIXELS) {
                    throw new UnreadableException("有图片尺寸过大，无法识别");
                }
                // 长截图按短边保留清晰度
                int target = Math.max(w, h) > 3 * Math.min(w, h) ? MAX_SIDE * 2 : MAX_SIDE;
                int side = Math.max(w, h);
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, side / target);
                param.setSourceSubsampling(step, step, 0, 0);
                BufferedImage img = reader.read(0, param);
                return jpeg(fit(img, target, exifOrientation(body)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return original;
        }
    }

    static Pdf pdf(byte[] body, boolean allowScan) throws UnreadableException {
        try {
            if (!PDF_SLOTS.tryAcquire(10, TimeUnit.SECONDS)) {
                throw new UnreadableException("正在识别的报告较多，请稍后重试");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UnreadableException("有 PDF 文件无法读取，已跳过");
        }
        try {
            return readPdf(body, allowScan);
        } finally {
            PDF_SLOTS.release();
        }
    }

    private static Pdf readPdf(byte[] body, boolean allowScan) throws UnreadableException {
        try (PDDocument doc = Loader.loadPDF(body)) {
            int total = doc.getNumberOfPages();
            if (total == 0) {
                throw new UnreadableException("有 PDF 文件没有内容，已跳过");
            }
            int textPages = Math.min(total, MAX_TEXT_PAGES);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setStartPage(1);
            stripper.setEndPage(textPages);
            LimitedWriter out = new LimitedWriter();
            try {
                stripper.writeText(doc, out);
            } catch (LimitReached e) {
                // 已取够
            }
            String text = out.buf.toString().replaceAll("[ \\t]+", " ").replaceAll("\\n\\s*\\n+", "\n").trim();
            if (text.chars().filter(Character::isLetterOrDigit).count() >= MIN_TEXT_CHARS) {
                return new Pdf(text, List.of(), total, textPages, out.full || total > textPages);
            }
            if (!allowScan) {
                throw new UnreadableException("暂未开启识图功能，扫描版 PDF 无法提取");
            }
            int scanPages = Math.min(total, MAX_SCAN_PAGES);
            PDFRenderer renderer = new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            List<VisionImage> pages = new ArrayList<>();
            for (int i = 0; i < scanPages; i++) {
                PDRectangle box = doc.getPage(i).getCropBox();
                float side = Math.max(1f, Math.max(box.getWidth(), box.getHeight()));
                pages.add(jpeg(renderer.renderImage(i, Math.min(3f, SCAN_SIDE / side), ImageType.RGB)));
            }
            return new Pdf(null, pages, total, scanPages, total > scanPages);
        } catch (InvalidPasswordException e) {
            throw new UnreadableException("有 PDF 文件已加密，无法读取");
        } catch (IOException | RuntimeException | LinkageError e) {
            throw new UnreadableException("有 PDF 文件无法读取，已跳过");
        }
    }

    private static final class LimitReached extends IOException {}

    private static final class LimitedWriter extends Writer {
        final StringBuilder buf = new StringBuilder();
        boolean full;

        @Override
        public void write(char[] c, int off, int len) throws IOException {
            int room = MAX_TEXT_CHARS - buf.length();
            buf.append(c, off, Math.min(room, len));
            if (len >= room) {
                full = true;
                throw new LimitReached();
            }
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }

    private static BufferedImage fit(BufferedImage src, int target, int orientation) {
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min(1d, (double) target / Math.max(w, h));
        int sw = Math.max(1, (int) Math.round(w * scale));
        int sh = Math.max(1, (int) Math.round(h * scale));
        boolean swap = orientation == 6 || orientation == 8;
        BufferedImage dst = new BufferedImage(swap ? sh : sw, swap ? sw : sh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, dst.getWidth(), dst.getHeight());
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            AffineTransform t = new AffineTransform();
            switch (orientation) {
                case 3 -> {
                    t.translate(sw, sh);
                    t.rotate(Math.PI);
                }
                case 6 -> {
                    t.translate(sh, 0);
                    t.rotate(Math.PI / 2);
                }
                case 8 -> {
                    t.translate(0, sw);
                    t.rotate(-Math.PI / 2);
                }
                default -> { }
            }
            g.setTransform(t);
            g.drawImage(src, 0, 0, sw, sh, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static VisionImage jpeg(BufferedImage img) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.85f);
            writer.write(null, new IIOImage(img, null, null), p);
        } finally {
            writer.dispose();
        }
        return new VisionImage(Base64.getEncoder().encodeToString(bytes.toByteArray()), "image/jpeg");
    }

    /** 读 JPEG 的 EXIF 方向，读不到按 1 处理。重新编码会丢掉这个标记。 */
    static int exifOrientation(byte[] b) {
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
            return 1;
        }
        try {
            int i = 2;
            while (i + 4 < b.length && (b[i] & 0xFF) == 0xFF) {
                int marker = b[i + 1] & 0xFF;
                int len = u16(b, i + 2, false);
                if (marker == 0xDA || len < 2) {
                    return 1;
                }
                if (marker == 0xE1 && len > 16 && b[i + 4] == 'E' && b[i + 5] == 'x' && b[i + 6] == 'i' && b[i + 7] == 'f') {
                    int tiff = i + 10;
                    boolean le = b[tiff] == 'I';
                    int ifd = tiff + ((u16(b, tiff + (le ? 6 : 4), le) << 16) | u16(b, tiff + (le ? 4 : 6), le));
                    int n = u16(b, ifd, le);
                    for (int k = 0; k < n; k++) {
                        int e = ifd + 2 + k * 12;
                        if (u16(b, e, le) == 0x0112) {
                            return u16(b, e + 8, le);
                        }
                    }
                    return 1;
                }
                i += 2 + len;
            }
        } catch (RuntimeException e) {
            return 1;
        }
        return 1;
    }

    private static int u16(byte[] b, int i, boolean le) {
        int x = b[i] & 0xFF;
        int y = b[i + 1] & 0xFF;
        return le ? (y << 8) | x : (x << 8) | y;
    }
}
