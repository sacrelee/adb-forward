package local.caradb.forward;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

final class Engine {
    static Process spawn(Context context) throws IOException {
        String path = context.getApplicationInfo().nativeLibraryDir + "/libcaradb.so";
        return new ProcessBuilder(path).redirectError(new File("/dev/null")).start();
    }
    static void send(Process p, JSONObject request) throws IOException {
        OutputStream stream = p.getOutputStream();
        stream.write((request.toString()+"\n").getBytes(StandardCharsets.UTF_8));
        stream.flush();
    }
    static BufferedReader reader(Process p) {
        return new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
    }
    static String check(Context c, String text) throws Exception {
        Process p = spawn(c);
        try (BufferedReader in = reader(p)) {
            send(p,new JSONObject().put("Mode","check").put("Config",text));
            String line = in.readLine();
            if (line == null) throw new IOException("启动失败");
            JSONObject msg = new JSONObject(line);
            if (!msg.getString("kind").equals("config")) throw new IllegalArgumentException(msg.getString("message"));
            return msg.getString("message");
        } finally {
            p.destroy();
        }
    }
}
