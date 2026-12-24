package de.studio.camera;

import android.util.Size;
import java.nio.ByteBuffer;
import org.jcodec.codecs.h264.H264Encoder;
import org.jcodec.codecs.h264.encode.H264FixedRateControl;
import org.jcodec.common.VideoEncoder.EncodedFrame;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Picture;
import static android.opengl.GLES20.*;

// Used only when Android gives EGL an unusable encoder surface.
final class SoftwareAvc {
    private final int width, height;
    private final ByteBuffer pixels, output;
    private final byte[] rgba;
    private final Picture picture;
    private final int bitsPerBlock, fps;
    private H264Encoder encoder;
    private long nextKey;

    SoftwareAvc(Size size, int fps, int mbps) {
        width = size.getWidth();
        height = size.getHeight();
        pixels = ByteBuffer.allocateDirect(width * height * 4);
        rgba = new byte[pixels.capacity()];
        output = ByteBuffer.allocate(width * height * 2);
        picture = Picture.create(width,height,ColorSpace.YUV420J);
        int blocks = ((width+15)/16) * ((height+15)/16);
        this.fps = fps;
        bitsPerBlock = Math.max(1, mbps * 1_000_000 / fps / blocks);
    }

    void send(Transport mux) {
        long time = mux.nowUs();
        pixels.clear();
        glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        pixels.get(rgba);
        // OpenGL rows run bottom up. JCodec stores each YUV sample offset by 128.
        byte[][] planes = picture.getData();
        int luma = 0, chroma = 0;
        for (int y = 0; y < height; y++) {
            int i = (height-1-y)*width*4;
            for (int x = 0; x < width; x++, i += 4) {
                int r = rgba[i]&255, g = rgba[i+1]&255, b = rgba[i+2]&255;
                planes[0][luma++] = (byte)(((66*r + 129*g + 25*b + 128) >> 8) - 112);
                if (((x|y)&1) == 0) {
                    planes[1][chroma] = (byte)((-38*r - 74*g + 112*b + 128) >> 8);
                    planes[2][chroma++] = (byte)((112*r - 94*g - 18*b + 128) >> 8);
                }
            }
        }
        output.clear();
        // A new encoder starts with an IDR frame and fresh parameter sets.
        if (mux.takeKeyRequest() || time >= nextKey) {
            encoder = new H264Encoder(new H264FixedRateControl(bitsPerBlock));
            encoder.setMotionSearchRange(0);
            encoder.setKeyInterval(fps);
        }
        EncodedFrame frame = encoder.encodeFrame(picture,output);
        if (frame.isKeyFrame()) nextKey = time + 1_000_000;
        ByteBuffer data = frame.getData();
        ByteBuffer unit = ByteBuffer.allocate(data.remaining()+6);
        unit.putInt(1).put((byte)9).put((byte)0xf0).put(data);
        mux.send(true,frame.isKeyFrame(),time,unit.array());
    }
}
