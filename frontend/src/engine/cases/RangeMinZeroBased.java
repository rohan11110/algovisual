class Solution {
    int[] st;

    public int rangeMin(int[] a, int l, int r) {
        st = new int[a.length * 4];
        make(a, 0, 0, a.length - 1);
        return ask(0, 0, a.length - 1, l, r);
    }

    int make(int[] a, int i, int s, int e) {
        if (s == e) return st[i] = a[s];
        int m = s + (e - s) / 2;
        int left = 2 * i + 1, right = 2 * i + 2;
        make(a, left, s, m);
        make(a, right, m + 1, e);
        st[i] = Math.min(st[left], st[right]);
        return st[i];
    }

    int ask(int i, int s, int e, int l, int r) {
        if (l <= s && e <= r) return st[i];
        if (e < l || s > r) return Integer.MAX_VALUE;
        int m = s + (e - s) / 2;
        return Math.min(ask(2 * i + 1, s, m, l, r), ask(2 * i + 2, m + 1, e, l, r));
    }
}
