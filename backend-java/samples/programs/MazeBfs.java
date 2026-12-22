import java.util.ArrayDeque;
import java.util.Queue;

public class MazeBfs {
    static int shortest(int[][] m) {
        int rows = m.length, cols = m[0].length;
        boolean[][] seen = new boolean[rows][cols];
        int[][] moves = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        Queue<int[]> q = new ArrayDeque<>();
        q.offer(new int[] {0, 0, 0});
        seen[0][0] = true;
        while (!q.isEmpty()) {
            int[] cur = q.poll();
            if (cur[0] == rows - 1 && cur[1] == cols - 1) {
                return cur[2];
            }
            for (int[] d : moves) {
                int r = cur[0] + d[0];
                int c = cur[1] + d[1];
                if (r >= 0 && c >= 0 && r < rows && c < cols && m[r][c] == 0 && !seen[r][c]) {
                    seen[r][c] = true;
                    q.offer(new int[] {r, c, cur[2] + 1});
                }
            }
        }
        return -1;
    }

    public static void main(String[] args) {
        int[][] m = {{0, 0, 1, 0}, {1, 0, 1, 0}, {0, 0, 0, 0}, {0, 1, 1, 0}};
        System.out.println(shortest(m));
    }
}
