import java.util.ArrayList;
import java.util.List;

public class ForkProcesses {
    public static void main(String[] args) {
        List<Process> started = new ArrayList<>();
        try {
            for (int i = 0; i < 200; i++) {
                started.add(new ProcessBuilder("sleep", "30").start());
            }
            System.out.println("started " + started.size());
        } catch (Throwable e) {
            System.out.println("blocked after " + started.size());
        }
    }
}
