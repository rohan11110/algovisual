import java.nio.file.Files;
import java.nio.file.Path;

public class WriteFile {
    public static void main(String[] args) {
        try {
            Files.writeString(Path.of("/opt/dsaviz/pwned.txt"), "x");
            System.out.println("wrote");
        } catch (Exception e) {
            System.out.println("blocked");
        }
    }
}
