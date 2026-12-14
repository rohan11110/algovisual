public class HugeAllocation {
    public static void main(String[] args) {
        long[] big = new long[400_000_000];
        System.out.println(big.length);
    }
}
