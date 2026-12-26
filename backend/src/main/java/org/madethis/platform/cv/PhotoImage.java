/*
 * Decode a bounded local byte array. The submitted filename is never needed.
 * ImageIO identifies actual JPEG, PNG and WebP bytes before we allocate pixels.
 * The WebP reader comes from TwelveMonkeys. The JDK supplies JPEG and PNG.
 * Reject an oversized canvas before decoding, even for a tiny compressed body.
 * Draw a single frame onto a new RGB canvas and flatten transparency onto white.
 * Encoding this fresh canvas strips original metadata and any extra file content.
 * Limit concurrent decoding to keep the JVM's memory budget predictable.
 */
package org.madethis.platform.cv;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Only this processed JPEG can be stored. Raw uploaded data stays in memory. */
record PhotoImage(byte[] bytes, int width, int height) {
    private static final Semaphore DECODER = new Semaphore(1); // A second large upload must retry.
    static PhotoImage process(byte[] data,String type) {
        if (data.length == 0 || data.length > 3*1024*1024) throw new CvService.Problem("INVALID_PHOTO",null);
        if (!DECODER.tryAcquire()) throw new CvService.Problem("PHOTO_BUSY",null);
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader = ImageIO.getImageReaders(input).next(); // An unrecognized signature has no reader.
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                // fix: A Content-Type may include a charset. Compare the parsed type and subtype to detected bytes.
                var media=org.springframework.http.MediaType.parseMediaType(type);
                CvDocument.require(Set.of("jpeg","png","webp").contains(format)
                        && media.getType().equals("image") && media.getSubtype().equals(format));
                reader.setInput(input,true,true); // Sequential access, ignore optional metadata.
                int w=reader.getWidth(0), h=reader.getHeight(0);
                CvDocument.require(w>0 && h>0 && w<=4096 && h<=4096 && (long)w*h<=8_000_000);
                double scale=Math.min(1.0,1024.0/Math.max(w,h)); // Never enlarge an original.
                int width=Math.max(1,(int)(w*scale)),height=Math.max(1,(int)(h*scale));
                var canvas=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                var pen=canvas.createGraphics();
                try {
                    pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    pen.drawImage(reader.read(0),0,0,width,height,Color.WHITE,null);
                } finally { pen.dispose(); }
                var result=new ByteArrayOutputStream();
                try (var output=new MemoryCacheImageOutputStream(result)) {
                    CvDocument.require(ImageIO.write(canvas,"jpeg",output));
                }
                CvDocument.require(result.size()>0 && result.size()<=1024*1024);
                return new PhotoImage(result.toByteArray(),width,height);
            } finally { reader.dispose(); } // Release decoder resources even for an invalid image.
        } catch (IOException | RuntimeException rejected) {
            throw new CvService.Problem("INVALID_PHOTO",null); // Never return decoder internals or uploaded bytes.
        } finally { DECODER.release(); }
    }
}
