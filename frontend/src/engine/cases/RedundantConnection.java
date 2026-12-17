class Solution {
    public int[] findRedundantConnection(int[][] edges) {
        int[] root = new int[edges.length + 1];
        for (int i = 0; i < root.length; i++) root[i] = i;
        for (int[] e : edges) {
            int a = find(root, e[0]);
            int b = find(root, e[1]);
            if (a == b) return e;
            root[a] = b;
        }
        return new int[0];
    }

    private int find(int[] p, int x) {
        while (x != p[x]) {
            p[x] = p[p[x]];
            x = p[x];
        }
        return x;
    }
}
