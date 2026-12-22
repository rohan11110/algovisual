class Solution {
    public int networkDelayTime(int[][] times, int n, int k) {
        int INF = 1000000;
        int[][] d = new int[n + 1][n + 1];
        for (int[] r : d) Arrays.fill(r, INF);
        for (int i = 1; i <= n; i++) d[i][i] = 0;
        for (int[] t : times) d[t[0]][t[1]] = t[2];
        for (int m = 1; m <= n; m++) {
            for (int i = 1; i <= n; i++) {
                for (int j = 1; j <= n; j++) {
                    d[i][j] = Math.min(d[i][j], d[i][m] + d[m][j]);
                }
            }
        }
        int out = 0;
        for (int i = 1; i <= n; i++) out = Math.max(out, d[k][i]);
        return out == INF ? -1 : out;
    }
}
