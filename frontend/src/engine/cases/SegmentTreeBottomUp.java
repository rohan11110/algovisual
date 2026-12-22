class Solution {
    public int maxAfterUpdate(int[] a, int at, int value) {
        int n = a.length;
        int[] t = new int[2 * n];
        for (int i = 0; i < n; i++) t[n + i] = a[i];
        for (int i = n - 1; i > 0; i--) t[i] = Math.max(t[i << 1], t[i << 1 | 1]);
        int p = at + n;
        t[p] = value;
        while (p > 1) {
            t[p >> 1] = Math.max(t[p], t[p ^ 1]);
            p >>= 1;
        }
        return t[1];
    }
}
