class Solution {
    Integer[][] cache;
    public int longestCommonSubsequence(String x, String y) {
        cache = new Integer[x.length()][y.length()];
        return go(x, y, 0, 0);
    }
    int go(String x, String y, int i, int j) {
        if (i == x.length() || j == y.length()) return 0;
        if (cache[i][j] != null) return cache[i][j];
        int r;
        if (x.charAt(i) == y.charAt(j)) {
            r = 1 + go(x, y, i + 1, j + 1);
        } else {
            r = Math.max(go(x, y, i + 1, j), go(x, y, i, j + 1));
        }
        cache[i][j] = r;
        return r;
    }
}
