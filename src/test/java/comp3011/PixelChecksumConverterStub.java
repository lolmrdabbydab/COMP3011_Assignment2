/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.nio.ByteBuffer;
import java.util.zip.CRC32;

import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameConverter;

// Headless stand-in for JavaFXFrameConverter: a frame's "image" is the CRC of its processed pixels
final class PixelChecksumConverterStub extends FrameConverter<Long> {

    // -= Functions =-
    @Override
    public Long convert(Frame frame) {
        CRC32 crc = new CRC32();
        crc.update(((ByteBuffer) frame.image[0]).duplicate().clear());
        return crc.getValue();
    }

    @Override
    public Frame convert(Long checksum) {
        throw new UnsupportedOperationException("A checksum cannot be turned back into a frame");
    }
}
