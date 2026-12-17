class Solution {
    public int orangesRotting(int[][] grid) {
        Queue<int[]> q = new LinkedList<>();
        int fresh = 0;
        int m = grid.length, n = grid[0].length;
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < n; j++) {
                if (grid[i][j] == 2) q.add(new int[]{i, j});
                else if (grid[i][j] == 1) fresh++;
            }
        }
        int time = 0;
        int[] dx = {0, 0, 1, -1}, dy = {1, -1, 0, 0};
        while (!q.isEmpty() && fresh > 0) {
            int size = q.size();
            time++;
            for (int s = 0; s < size; s++) {
                int[] p = q.remove();
                for (int d = 0; d < 4; d++) {
                    int x = p[0] + dx[d], y = p[1] + dy[d];
                    if (x >= 0 && y >= 0 && x < m && y < n && grid[x][y] == 1) {
                        grid[x][y] = 2;
                        fresh--;
                        q.add(new int[]{x, y});
                    }
                }
            }
        }
        return fresh == 0 ? time : -1;
    }
}
