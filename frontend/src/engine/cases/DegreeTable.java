class Solution {
    public int[] degrees(int[][] table) {
        int[] out = new int[table.length];
        for (int i = 0; i < table.length; i++) {
            for (int j = 0; j < table.length; j++) {
                if (table[i][j] == 1) {
                    out[i]++;
                }
            }
        }
        return out;
    }
}
