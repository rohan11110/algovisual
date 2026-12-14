import java.util.Arrays;

public class HugeTrace {
    public static void main(String[] args) {
        int[] a = new int[10_000];
        for (int round = 1; round <= 40; round++) {
            Arrays.fill(a, round);
        }
        System.out.println(a[0]);
    }
}
