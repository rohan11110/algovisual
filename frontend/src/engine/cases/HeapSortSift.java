class Solution {
    public int[] sortArray(int[] a) {
        int n = a.length;
        for (int i = n / 2 - 1; i >= 0; i--) sift(a, i, n);
        for (int end = n - 1; end > 0; end--) {
            int t = a[0];
            a[0] = a[end];
            a[end] = t;
            sift(a, 0, end);
        }
        return a;
    }

    void sift(int[] a, int i, int n) {
        int big = i, l = 2 * i + 1, r = 2 * i + 2;
        if (l < n && a[l] > a[big]) big = l;
        if (r < n && a[r] > a[big]) big = r;
        if (big != i) {
            int t = a[i];
            a[i] = a[big];
            a[big] = t;
            sift(a, big, n);
        }
    }
}
