public class NQueens {
    static int n = 5;
    static int[] cols = new int[n];
    static int solutions = 0;

    static boolean safe(int row, int col) {
        for (int r = 0; r < row; r++) {
            int c = cols[r];
            if (c == col || Math.abs(c - col) == row - r) {
                return false;
            }
        }
        return true;
    }

    static void place(int row) {
        if (row == n) {
            solutions++;
            return;
        }
        for (int col = 0; col < n; col++) {
            if (safe(row, col)) {
                cols[row] = col;
                place(row + 1);
            }
        }
    }

    public static void main(String[] args) {
        place(0);
        System.out.println(solutions);
    }
}
