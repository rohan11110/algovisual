public class SystemExit {
    public static void main(String[] args) {
        int[] a = new int[3];
        a[1] = 5;
        System.out.println("before exit");
        System.exit(3);
        System.out.println("never printed");
    }
}
