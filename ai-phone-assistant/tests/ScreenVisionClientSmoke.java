package com.example.aiphoneassistant;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.imageio.ImageIO;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** Exercises exactly the blocking production API used by the consent dialog. Synthetic images only. */
public final class ScreenVisionClientSmoke {
    static int checks;
    static void yes(boolean v,String why) { if (!v) throw new AssertionError(why); checks++; }
    interface Attempt { void run() throws Exception; }
    static void refused(Attempt op,String expected) throws Exception {
        try { op.run(); throw new AssertionError("Unexpected success: "+expected); }
        catch(ScreenVisionException e) { yes(e.getMessage().contains(expected),e.getMessage()); }
    }
    static JSONObject report() throws Exception {
        return new JSONObject().put("summary","На экране две карточки чая.")
            .put("explanation","Первая карточка дешевле на 40 ₽.")
            .put("text",new JSONArray().put("Каталог"))
            .put("images",new JSONArray().put("Две упаковки"))
            .put("tables",new JSONArray().put("A — 160 ₽; B — 200 ₽"))
            .put("cards",new JSONArray().put("A — 160 ₽").put("B — 200 ₽"))
            .put("controls",new JSONArray().put("Поиск"))
            .put("uncertainty",new JSONArray().put("Доставка не указана"));
    }
    static String wrap(String content) throws Exception {
        return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason","stop")
                .put("message",new JSONObject().put("role","assistant").put("content",content)))).toString();
    }
    public static void main(String[] args) throws Exception {
        // This temporary PKCS12 contains only this loopback server's throwaway test certificate.
        char[] testPassword="local-vision-test".toCharArray();
        KeyStore ks=KeyStore.getInstance("PKCS12");
        try(FileInputStream in=new FileInputStream(args[0])) { ks.load(in,testPassword); }
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks,testPassword);
        SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(km.getKeyManagers(),null,null);
        HttpsServer server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setHttpsConfigurator(new HttpsConfigurator(ssl));
        ExecutorService workers=Executors.newCachedThreadPool();server.setExecutor(workers);
        AtomicInteger posts=new AtomicInteger(), forwarded=new AtomicInteger();
        AtomicReference<String> sent=new AtomicReference<>(),auth=new AtomicReference<>(),method=new AtomicReference<>();
        CountDownLatch arrived=new CountDownLatch(1);
        String good=wrap(report().toString());
        server.createContext("/", ex -> {
            try {
                String path=ex.getRequestURI().getPath();posts.incrementAndGet();
                sent.set(new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                auth.set(ex.getRequestHeaders().getFirst("Authorization"));method.set(ex.getRequestMethod());
                int code=200;String response=good;
                if(path.equals("/redirect")) { code=307;ex.getResponseHeaders().set("Location","/do-not-call"); }
                if(path.equals("/do-not-call"))forwarded.incrementAndGet();
                if(path.equals("/quota")) { code=429;response="DO_NOT_LEAK_ERROR_BODY"; }
                if(path.equals("/long")) response="x".repeat(65537);
                if(path.equals("/bad")) response="{\"bad\":true}";
                if(path.equals("/cancel")) { arrived.countDown();Thread.sleep(800); }
                byte[] bytes=response.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type","application/json");
                ex.sendResponseHeaders(code,bytes.length);ex.getResponseBody().write(bytes);
            } catch(Exception ignored) { /* cancellation closes the test socket */ }
            finally { ex.close(); }
        });
        server.start();
        try {
            BufferedImage img=new BufferedImage(200,100,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=img.createGraphics();g.setColor(Color.WHITE);g.fillRect(0,0,200,100);
            g.setColor(Color.BLACK);g.drawString("A: 160 | B: 200",15,50);g.dispose();
            ByteArrayOutputStream out=new ByteArrayOutputStream();ImageIO.write(img,"jpeg",out);
            byte[] jpeg=out.toByteArray(); String model="test-vision",key="dummy-local",q="Сравни цены.";
            URI base=URI.create("https://127.0.0.1:"+server.getAddress().getPort());
            ScreenVisionClient c=new ScreenVisionClient();
            String result=c.analyze(base.resolve("/v1/chat/completions"),model,key,q,jpeg).render();
            yes(result.contains("40 ₽")&&result.contains("A — 160 ₽")&&result.contains("Доставка не указана"),"structured report");
            yes(result.indexOf("Таблицы")<result.indexOf("Карточки"),"sections");
            yes(posts.get()==1 && "POST".equals(method.get()),"single POST");
            yes("Bearer dummy-local".equals(auth.get()),"test bearer header");
            JSONObject body=new JSONObject(sent.get());
            yes(body.getString("model").equals(model)&&!body.has("tools")&&!sent.get().contains(key),"no tools or persisted key");
            JSONArray parts=body.getJSONArray("messages").getJSONObject(1).getJSONArray("content");
            yes(parts.length()==2 && parts.getJSONObject(0).getString("text").equals(q),"question");
            yes(parts.getJSONObject(1).getJSONObject("image_url").getString("url")
                    .equals("data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(jpeg)),"exact reviewed JPEG");
            refused(()->c.analyze(base,model,key,q,jpeg),"снова");
            refused(()->new ScreenVisionClient().analyze(base.resolve("/redirect"),model,key,q,jpeg),"307");
            yes(forwarded.get()==0 && posts.get()==2,"no redirects or retries");
            refused(()->new ScreenVisionClient().analyze(base.resolve("/quota"),model,key,q,jpeg),"429");
            refused(()->new ScreenVisionClient().analyze(base.resolve("/long"),model,key,q,jpeg),"велик");
            refused(()->new ScreenVisionClient().analyze(base.resolve("/bad"),model,key,q,jpeg),"структурированное");
            int prev=posts.get();
            refused(()->new ScreenVisionClient().analyze(URI.create("http://localhost"),model,key,q,jpeg),"HTTPS");
            refused(()->new ScreenVisionClient().analyze(base.resolve("/v1?token=bad"),model,key,q,jpeg),"HTTPS");
            refused(()->new ScreenVisionClient().analyze(base,model,key,q,new byte[1000001]),"Снимок");
            refused(()->new ScreenVisionClient().analyze(base,model,"x\r\ny",q,jpeg),"Проверь");
            ScreenVisionClient early=new ScreenVisionClient();early.cancel();
            refused(()->early.analyze(base,model,key,q,jpeg),"отменён");
            yes(prev==posts.get(),"invalid/cancelled before network");
            refused(()->ScreenVisionClient.parse(wrap(report().put("actions",new JSONArray()).toString())),"структурированное");
            refused(()->ScreenVisionClient.parse(wrap(report().put("text","invalid type").toString())),"структурированное");
            refused(()->ScreenVisionClient.parse(wrap(report().put("cards",new JSONArray().put("x".repeat(351))).toString())),"структурированное");
            refused(()->ScreenVisionClient.parse(wrap("{}".repeat(2))),"структурированное");
            refused(()->ScreenVisionClient.parse("{\"x\":"+"[".repeat(17)+"0"+"]".repeat(17)+"}"),"структурированное");
            ScreenVisionReport hint=ScreenVisionClient.parse(wrap(report()
                .put("controls",new JSONArray().put("B2")).put("uncertainty",new JSONArray()).toString()));
            yes(!hint.uncertain && hint.controls.equals(java.util.List.of("B2")), "bounded hint passed to planner");
            yes(ScreenVisionClient.parse(wrap(report().toString())).uncertain,"uncertainty survives decoding");
            String fenced=ScreenVisionClient.parse(wrap("```json\n"+report()+"\n```")).render();
            yes(fenced.equals(result),"single wrapped JSON");
            ScreenVisionClient mid=new ScreenVisionClient();
            Future<?> f=workers.submit(()->{try {refused(()->mid.analyze(base.resolve("/cancel"),model,key,q,jpeg),"отменён");}
                catch(Exception e){throw new RuntimeException(e);}});
            yes(arrived.await(4,TimeUnit.SECONDS),"pending");
            mid.cancel();f.get(5,TimeUnit.SECONDS);
            System.out.println("ScreenVisionClient HTTPS loopback: "+checks+" checks passed; no external provider or real screen.");
        } finally {server.stop(0); workers.shutdownNow();}
    }
}
