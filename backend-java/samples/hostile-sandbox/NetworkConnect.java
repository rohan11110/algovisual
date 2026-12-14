import java.net.InetSocketAddress;
import java.net.Socket;

public class NetworkConnect {
    public static void main(String[] args) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("1.1.1.1", 80), 2000);
            System.out.println("connected");
        } catch (Exception e) {
            System.out.println("blocked");
        }
    }
}
