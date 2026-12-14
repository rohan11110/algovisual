import java.util.stream.IntStream;

public class SumStyles {
    static int forLoop(int[] a) {
        int s = 0;
        for (int i = 0; i < a.length; i++) s += a[i];
        return s;
    }

    static int whileLoop(int[] a) {
        int s = 0, i = 0;
        while (i < a.length) {
            s += a[i];
            i++;
        }
        return s;
    }

    static int recursive(int[] a, int i) {
        return i == a.length ? 0 : a[i] + recursive(a, i + 1);
    }

    static int stream(int[] a) {
        return IntStream.of(a).map(x -> x).sum();
    }

    public static void main(String[] args) {
        int[] a = {4, 8, 15, 16, 23, 42};
        System.out.println(forLoop(a) + " " + whileLoop(a) + " " + recursive(a, 0) + " " + stream(a));
    }
}
