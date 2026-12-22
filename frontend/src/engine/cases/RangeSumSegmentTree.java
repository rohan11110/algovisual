class Solution {
    private int[] tree;

    public int[] rangeSums(int[] nums, int[][] queries) {
        tree = new int[4 * nums.length];
        build(nums, 1, 0, nums.length - 1);
        update(1, 0, nums.length - 1, 2, 7);
        int[] out = new int[queries.length];
        for (int q = 0; q < queries.length; q++) {
            out[q] = query(1, 0, nums.length - 1, queries[q][0], queries[q][1]);
        }
        return out;
    }

    private void build(int[] nums, int node, int lo, int hi) {
        if (lo == hi) {
            tree[node] = nums[lo];
            return;
        }
        int mid = (lo + hi) / 2;
        build(nums, 2 * node, lo, mid);
        build(nums, 2 * node + 1, mid + 1, hi);
        tree[node] = tree[2 * node] + tree[2 * node + 1];
    }

    private void update(int node, int lo, int hi, int at, int value) {
        if (lo == hi) {
            tree[node] = value;
            return;
        }
        int mid = (lo + hi) / 2;
        if (at <= mid) update(2 * node, lo, mid, at, value);
        else update(2 * node + 1, mid + 1, hi, at, value);
        tree[node] = tree[2 * node] + tree[2 * node + 1];
    }

    private int query(int node, int lo, int hi, int from, int to) {
        if (to < lo || hi < from) return 0;
        if (from <= lo && hi <= to) return tree[node];
        int mid = (lo + hi) / 2;
        return query(2 * node, lo, mid, from, to) + query(2 * node + 1, mid + 1, hi, from, to);
    }
}
