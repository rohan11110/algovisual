class Solution {
    public void gameOfLife(int[][] board) {
        int m = board.length, n = board[0].length;
        int[][] next = new int[m][n];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < n; j++) {
                int live = 0;
                for (int a = -1; a <= 1; a++) {
                    for (int b = -1; b <= 1; b++) {
                        int r = i + a, c = j + b;
                        if ((a != 0 || b != 0) && r >= 0 && c >= 0 && r < m && c < n) live += board[r][c];
                    }
                }
                next[i][j] = live == 3 || (live == 2 && board[i][j] == 1) ? 1 : 0;
            }
        }
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < n; j++) {
                board[i][j] = next[i][j];
            }
        }
    }
}
