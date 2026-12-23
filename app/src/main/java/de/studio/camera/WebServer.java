package de.studio.camera;

import android.content.*;
import android.content.res.AssetManager;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.*;

final class WebServer extends Thread {
    private final ServerSocket listener;
    private final String address, pin, session = UUID.randomUUID().toString(), path;
    private final Studio studio;
    private final AssetManager assets;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(0,16,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private int failures;
    private long blocked;

    WebServer(Context context, Studio studio, String address, String pin) throws IOException {
        super("StudioHTTP");
        this.studio = studio;
        this.address = address;
        this.pin = pin;
        assets = context.getAssets();
        SharedPreferences prefs = context.getSharedPreferences("studio",0);
        String token = prefs.getString("token",null);
        if (token == null) {
            token = UUID.randomUUID().toString().replace("-","");
            prefs.edit().putString("token",token).apply();
        }
        path = "/" + token + "/live.ts";
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"),8080));
    }

    @Override public void run() {
        while (!listener.isClosed()) {
            try {
                Socket s = listener.accept();
                if (!address.equals(s.getLocalAddress().getHostAddress()) && !s.getLocalAddress().isLoopbackAddress()) {
                    s.close();
                    continue;
                }
                sockets.add(s);
                try { pool.execute(() -> serve(s)); }
                catch (RejectedExecutionException full) { sockets.remove(s); s.close(); }
            } catch (IOException e) { break; }
        }
    }

    void close() {
        try { listener.close(); } catch (IOException ignored) {}
        pool.shutdownNow();
        for (Socket s : sockets) try { s.close(); } catch (IOException ignored) {}
    }

    private synchronized int pair(String attempt) {
        if (SystemClock.elapsedRealtime() < blocked) return 429;
        if (pin.equals(attempt)) { failures = 0; return 200; }
        if (++failures >= 5) { blocked = SystemClock.elapsedRealtime()+30000; failures=0; return 429; }
        return 401;
    }

    private void serve(Socket s) {
        try (s) {
            s.setSoTimeout(5000);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            StringBuilder request = new StringBuilder();
            int b;
            while ((b = in.read()) != -1) {
                request.append((char)b);
                int n = request.length();
                if (n > 16384) return;
                if (n >= 4 && b == 10 && request.substring(n-4).equals("\r\n\r\n")) break;
            }
            String[] lines = request.toString().split("\r\n");
            String[] line = lines[0].split(" ");
            if (line.length != 3) return;
            String method = line[0], route = line[1];
            Map<String,String> headers = new HashMap<>();
            for (String h : lines) {
                int i = h.indexOf(':');
                if (i > 0) headers.put(h.substring(0,i).toLowerCase(Locale.ROOT),h.substring(i+1).trim());
            }
            String host = headers.getOrDefault("host","").split(":")[0];
            if (!host.equals(address) && !host.equals("127.0.0.1") && !host.equals("localhost")) {
                json(out,403,"{}"); return;
            }
            if (route.equals(path) && (method.equals("GET") || method.equals("HEAD"))) {
                header(out,200,"video/mp2t",-1);
                if (method.equals("HEAD")) return;
                s.setSendBufferSize(128 * 1024);
                Transport.Client client = studio.mux.join();
                try {
                    Transport.Chunk chunk;
                    while ((chunk = client.packets.poll(20,TimeUnit.SECONDS))!=null && chunk.data().length>0)
                        out.write(chunk.data());
                } finally { studio.mux.leave(client); }
                return;
            }
            if (route.equals("/pair") && method.equals("POST")) {
                int code = pair(headers.get("x-pin"));
                json(out,code,code==200 ? new JSONObject().put("session",session).toString() : "{}");
                return;
            }
            if (route.equals("/api")) {
                if (!session.equals(headers.get("x-session"))) { json(out,401,"{}"); return; }
                FutureTask<String> job = new FutureTask<>(() -> {
                    if (method.equals("POST")) studio.change(headers.get("x-field"),headers.get("x-value"));
                    return studio.state().put("stream",path).toString();
                });
                studio.handler.post(job);
                try { json(out,200,job.get(6,TimeUnit.SECONDS)); }
                catch (ExecutionException | TimeoutException e) { json(out,409,"{}"); }
                return;
            }
            String type = switch (route) {
                case "/" -> "text/html; charset=utf-8";
                case "/style.css" -> "text/css";
                case "/app.js","/mpegts.js" -> "application/javascript";
                case "/manrope.woff2" -> "font/woff2";
                case "/manrope-LICENSE.txt","/mpegts-LICENSE.txt","/mpegts.js.LICENSE.txt" -> "text/plain";
                default -> null;
            };
            if (type == null) { json(out,404,"{}"); return; }
            try (InputStream file = assets.open(route.equals("/") ? "index.html" : route.substring(1))) {
                header(out,200,type,file.available());
                byte[] chunk = new byte[16384];
                for (int n; (n=file.read(chunk))!=-1;) out.write(chunk,0,n);
            }
        } catch (Exception ignored) {
            // Browsers and OBS disconnect when the source becomes inactive.
        } finally { sockets.remove(s); }
    }

    private void header(OutputStream out,int code,String type,int length) throws IOException {
        out.write(("HTTP/1.1 "+code+(code==200?" OK":" Error")+"\r\nContent-Type: "+type+
                "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff"+
                "\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n"+
                (length>=0 ? "Content-Length: "+length+"\r\n" : "")+"\r\n").getBytes(US_ASCII));
    }
    private void json(OutputStream out, int code,String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        header(out,code,"application/json; charset=utf-8",bytes.length);
        out.write(bytes);
    }
}
