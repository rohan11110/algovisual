class Solution {
    int[] up;

    public int findCircleNum(int[][] isConnected) {
        int n = isConnected.length, groups = n;
        up = new int[n];
        Arrays.fill(up, -1);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (isConnected[i][j] == 1) {
                    int a = top(i), b = top(j);
                    if (a == b) continue;
                    if (up[a] > up[b]) { int t = a; a = b; b = t; }
                    up[a] += up[b];
                    up[b] = a;
                    groups--;
                }
            }
        }
        return groups;
    }

    int top(int v) {
        return up[v] < 0 ? v : (up[v] = top(up[v]));
    }
}
