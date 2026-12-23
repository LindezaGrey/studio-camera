package de.studio.camera;

import android.graphics.SurfaceTexture;
import android.media.*;
import android.opengl.*;
import android.os.*;
import android.util.Size;
import android.view.Surface;
import java.nio.*;
import java.util.function.Consumer;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

final class Video {
    private final Transport mux;
    private final Consumer<String> failure;
    private MediaCodec encoder;
    private Surface input;
    private SurfaceTexture texture;
    Surface camera;
    private EGLDisplay display = EGL_NO_DISPLAY;
    private EGLSurface window = EGL_NO_SURFACE;
    private EGLContext context = EGL_NO_CONTEXT;
    private int program, tex, width, height;
    private byte[] config = new byte[0];
    private final float[] transform = new float[16];
    private final FloatBuffer vertices = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final HandlerThread output = new HandlerThread("H264");
    private volatile boolean closed;
    volatile long frames;

    Video(Transport mux, Consumer<String> failure) {
        this.mux = mux;
        this.failure = failure;
    }

    void open(Size size, int rotation, boolean mirror, int fps, int mbps, Handler handler) throws Exception {
        width = rotation % 180 == 0 ? size.getWidth() : size.getHeight();
        height = rotation % 180 == 0 ? size.getHeight() : size.getWidth();
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        format.setInteger(MediaFormat.KEY_BIT_RATE, mbps * 1_000_000);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        encoder = MediaCodec.createEncoderByType("video/avc");
        output.start();
        encoder.setCallback(callback, new Handler(output.getLooper()));
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = encoder.createInputSurface();
        encoder.start();

        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(display, null, 0, null, 0);
        EGLConfig[] configs = new EGLConfig[1];
        int[] attrs = {EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,
                EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,0x3142,1,EGL_NONE};
        eglChooseConfig(display, attrs, 0, configs, 0, 1, new int[1], 0);
        context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
                new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE}, 0);
        window = eglCreateWindowSurface(display, configs[0], input, new int[]{EGL_NONE}, 0);
        if (!eglMakeCurrent(display, window, window, context)) throw new IllegalStateException("EGL");
        program = glCreateProgram();
        shader(GL_VERTEX_SHADER, "attribute vec2 p,t; uniform mat4 m; varying vec2 uv;" +
                "void main(){gl_Position=vec4(p,0.,1.);uv=(m*vec4(t,0.,1.)).xy;}");
        shader(GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\n" +
                "precision mediump float; varying vec2 uv; uniform samplerExternalOES s;" +
                "void main(){gl_FragColor=texture2D(s,uv);}");
        glLinkProgram(program);
        glUseProgram(program);
        for (int y = -1; y <= 1; y += 2) for (int x = -1; x <= 1; x += 2) {
            int u = mirror ? -x : x, v = y;
            for (int i = 0; i < rotation; i += 90) { int prev = u; u = -v; v = prev; }
            vertices.put(x).put(y).put((u+1)/2f).put((v+1)/2f);
        }
        attribute("p", 0);
        attribute("t", 2);
        int[] name = new int[1];
        glGenTextures(1, name, 0);
        tex = name[0];
        int ext = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        glBindTexture(ext, tex);
        glTexParameteri(ext, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(ext, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        texture = new SurfaceTexture(tex);
        texture.setDefaultBufferSize(size.getWidth(), size.getHeight());
        texture.setOnFrameAvailableListener(this::render, handler);
        camera = new Surface(texture);
    }

    private void shader(int type, String src) {
        int shader = glCreateShader(type);
        glShaderSource(shader, src);
        glCompileShader(shader);
        glAttachShader(program, shader);
        glDeleteShader(shader);
    }
    private void attribute(String name, int at) {
        int loc = glGetAttribLocation(program, name);
        vertices.position(at);
        glEnableVertexAttribArray(loc);
        glVertexAttribPointer(loc, 2, GL_FLOAT, false, 16, vertices);
    }

    private void render(SurfaceTexture frame) {
        if (closed) return;
        try {
            frame.updateTexImage();
            frame.getTransformMatrix(transform);
            glViewport(0,0,width,height);
            glUniformMatrix4fv(glGetUniformLocation(program, "m"), 1, false, transform, 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(display, window, mux.nowUs() * 1000);
            if (!eglSwapBuffers(display, window)) throw new IllegalStateException();
        } catch (RuntimeException e) { failure.accept("Bildübertragung fehlgeschlagen."); }
    }

    private final MediaCodec.Callback callback = new MediaCodec.Callback() {
        public void onInputBufferAvailable(MediaCodec codec, int index) {}
        public void onError(MediaCodec codec, MediaCodec.CodecException e) {
            if (!closed) failure.accept("Der Videoencoder meldet einen Fehler.");
        }
        public void onOutputFormatChanged(MediaCodec codec, MediaFormat format) {
            ByteBuffer a = format.getByteBuffer("csd-0"), b = format.getByteBuffer("csd-1");
            if (a != null && b != null) {
                config = new byte[a.remaining()+b.remaining()];
                ByteBuffer.wrap(config).put(a).put(b);
            }
        }
        public void onOutputBufferAvailable(MediaCodec codec, int index, MediaCodec.BufferInfo info) {
            if (closed) return;
            try {
                ByteBuffer data = codec.getOutputBuffer(index);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    config = new byte[info.size];
                    data.get(config);
                } else if (info.size > 0) {
                    boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                    byte[] unit = new byte[6 + (key ? config.length : 0) + info.size];
                    ByteBuffer buf = ByteBuffer.wrap(unit);
                    buf.putInt(1).put((byte)9).put((byte)0xf0);
                    if (key) buf.put(config);
                    buf.put(data);
                    mux.send(true, key, info.presentationTimeUs, unit);
                    frames++;
                }
                codec.releaseOutputBuffer(index, false);
            } catch (RuntimeException e) {
                if (!closed) failure.accept("Der Videoencoder wurde angehalten.");
            }
        }
    };

    void close() {
        closed = true;
        if (camera != null) camera.release();
        if (texture != null) texture.release();
        if (display != EGL_NO_DISPLAY) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
            eglTerminate(display);
        }
        if (input != null) input.release();
        if (encoder != null) encoder.release();
        output.quitSafely();
    }
}
