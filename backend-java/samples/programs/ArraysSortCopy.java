import java.util.Arrays;

public class ArraysSortCopy {
    public static void main(String[] args) {
        int[] a = {9, 3, 7, 1};
        Arrays.sort(a);
        int[] b = new int[6];
        System.arraycopy(a, 0, b, 1, a.length);
        Arrays.fill(b, 5, 6, 42);
        int[] c = Arrays.copyOf(b, 3);
        System.out.println(Arrays.toString(b) + " " + Arrays.toString(c));
    }
}
