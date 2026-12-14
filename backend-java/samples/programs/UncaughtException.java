public class UncaughtException {
    static int at(int[] a, int i) {
        return a[i];
    }

    public static void main(String[] args) {
        int[] a = {1, 2, 3};
        System.out.println(at(a, 1));
        System.out.println(at(a, 5));
    }
}
