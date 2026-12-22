public class EditDistance {
    static int distance(String a, String b) {
        int[][] m = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            for (int j = 0; j <= b.length(); j++) {
                if (i == 0) {
                    m[i][j] = j;
                } else if (j == 0) {
                    m[i][j] = i;
                } else if (a.charAt(i - 1) == b.charAt(j - 1)) {
                    m[i][j] = m[i - 1][j - 1];
                } else {
                    m[i][j] = 1 + Math.min(m[i - 1][j - 1], Math.min(m[i - 1][j], m[i][j - 1]));
                }
            }
        }
        return m[a.length()][b.length()];
    }

    public static void main(String[] args) {
        System.out.println(distance("horse", "ros"));
    }
}
