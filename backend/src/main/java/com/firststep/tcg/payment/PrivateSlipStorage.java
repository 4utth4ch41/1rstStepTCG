package com.firststep.tcg.payment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;

import javax.imageio.ImageIO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Private-only storage: never reuses the public ProductImageStorage URL
 * namespace.
 */
@Service
public class PrivateSlipStorage {

    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private final Path directory;
    private final Path publicImages;

    public record StoredSlip(String key, String contentType) {

    }

    public PrivateSlipStorage(@Value("${app.payment-slips.directory:./data/private/payment-slips}") String directory,
            @Value("${app.product-images.directory:./data/product-images}") String publicImages) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.publicImages = Path.of(publicImages).toAbsolutePath().normalize();
        try {
            verifyPrivateDirectory();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot validate private slip directory", ex);
        }
    }

    // Resolve existing ancestors too, so symlink aliases to public storage are refused.
    private Path canonical(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return path.toRealPath();
        }
        return canonical(path.getParent()).resolve(path.getFileName()).normalize();
    }

    private void verifyPrivateDirectory() throws IOException {
        Path target = canonical(directory), images = canonical(publicImages);
        if (target.startsWith(images) || images.startsWith(target)) {
            throw new IllegalArgumentException("Private slip directory must be separate from public images");
        }
    }

    public StoredSlip store(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw invalid("สลิปต้องมีขนาดมากกว่า 0 และไม่เกิน 5 MB");
        }
        Path saved = null;
        boolean writing = false;
        // Avoid ImageIO's global disk cache: sensitive slip bytes must never be
        // copied to an unmanaged temporary directory, even during validation.
        try (var source = file.getInputStream(); var input = new javax.imageio.stream.MemoryCacheImageInputStream(source)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalid("รองรับสลิป JPEG และ PNG เท่านั้น");
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) {
                    throw invalid("รองรับสลิป JPEG และ PNG เท่านั้น");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 20_000_000) {
                    throw invalid("สลิปต้องมีความละเอียดไม่เกิน 20 ล้านพิกเซล");
                }
                var image = reader.read(0);
                writing = true;
                verifyPrivateDirectory();
                Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
                verifyPrivateDirectory();
                saved = Files.createTempFile(directory, "slip-", format.equals("jpeg") ? ".jpg" : ".png",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                try (var output = Files.newOutputStream(saved, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); var imageOutput = new javax.imageio.stream.MemoryCacheImageOutputStream(output)) {
                    if (!ImageIO.write(image, format, imageOutput)) {
                        throw new IOException("Image writer unavailable");
                    }
                }
                if (Files.size(saved) > MAX_BYTES) {
                    throw invalid("สลิปหลังตรวจสอบมีขนาดเกิน 5 MB");
                }
                return new StoredSlip(saved.getFileName().toString(), format.equals("jpeg") ? "image/jpeg" : "image/png");
            } finally {
                reader.dispose();
            }
        } catch (ResponseStatusException ex) {
            cleanupPartial(saved);
            throw ex;
        } catch (IOException ex) {
            cleanupPartial(saved);
            if (!writing) {
                throw invalid("อ่านสลิปไม่ได้ กรุณาเลือก JPEG หรือ PNG ที่ถูกต้อง");
            }
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "บันทึกสลิปไม่สำเร็จ กรุณาลองใหม่");
        } catch (UnsupportedOperationException ex) {
            cleanupPartial(saved);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "บันทึกสลิปไม่สำเร็จ กรุณาลองใหม่");
        } catch (RuntimeException ex) {
            cleanupPartial(saved);
            throw invalid("อ่านสลิปไม่ได้ กรุณาเลือก JPEG หรือ PNG ที่ถูกต้อง");
        }
    }

    public byte[] read(String key) {
        if (key == null
                || !key.matches("slip-[A-Za-z0-9-]+\\.(jpg|png)")) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "ไม่พบสลิป");
        }

        try {
            verifyPrivateDirectory();

            Path file = directory.resolve(key).normalize();

            if (!file.getParent().equals(directory)
                    || !Files.isRegularFile(
                            file, LinkOption.NOFOLLOW_LINKS)) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "ไม่พบสลิป");
            }

            long size = Files.size(file);
            if (size <= 0 || size > MAX_BYTES) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "ไม่พบสลิป");
            }

            byte[] content = Files.readAllBytes(file);

            if (content.length != size) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "ไม่พบสลิป");
            }

            return content;

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "อ่านไฟล์สลิปไม่สำเร็จ");
        }
    }

    public void delete(StoredSlip slip) {
        if (slip == null || !slip.key().matches("slip-[A-Za-z0-9-]+\\.(jpg|png)")) {
            throw new IllegalArgumentException("Invalid private slip key");
        }
        cleanupPartial(directory.resolve(slip.key()));
    }

    private void cleanupPartial(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Private slip cleanup failed; reconciliation required", ex);
        }
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
