import java.nio.file.Path;
import java.nio.file.Paths;

public class Main {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        Path root = Paths.get("").toAbsolutePath();
        MindMirrorServer server = new MindMirrorServer(port, root.resolve("public"), root.resolve("data"));
        server.start();
        System.out.println("Mind Mirror running at http://localhost:" + port);
    }
}
