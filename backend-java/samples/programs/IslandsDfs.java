// int[][] as a map of cells, explored in four directions by recursion.
public class IslandsDfs {
    static int count(int[][] m) {
        int found = 0;
        for (int r = 0; r < m.length; r++) {
            for (int c = 0; c < m[0].length; c++) {
                if (m[r][c] == 1) {
                    found++;
                    sink(m, r, c);
                }
            }
        }
        return found;
    }

    static void sink(int[][] m, int r, int c) {
        if (r < 0 || c < 0 || r >= m.length || c >= m[0].length || m[r][c] != 1) {
            return;
        }
        m[r][c] = 2;
        sink(m, r + 1, c);
        sink(m, r - 1, c);
        sink(m, r, c + 1);
        sink(m, r, c - 1);
    }

    public static void main(String[] args) {
        int[][] m = {{1, 1, 0, 0}, {0, 1, 0, 1}, {0, 0, 0, 1}, {1, 0, 0, 0}};
        System.out.println(count(m));
    }
}
