import java.nio.file.Files;
import java.nio.file.Path;

public class ReadHostFile {
    public static void main(String[] args) throws Exception {
        // Inside the sandbox only the container image is visible, never the host.
        System.out.println(Files.exists(Path.of("/Users")) || Files.exists(Path.of("/home/runner-host")));
    }
}
