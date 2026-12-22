class NumArray {
    private final int n;
    private final int[] tree;

    public NumArray(int[] nums) {
        n = nums.length;
        tree = new int[4 * n];
        build(nums, 1, 0, n - 1);
    }

    public void update(int index, int val) {
        set(1, 0, n - 1, index, val);
    }

    public int sumRange(int left, int right) {
        return sum(1, 0, n - 1, left, right);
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

    private void set(int node, int lo, int hi, int index, int val) {
        if (lo == hi) {
            tree[node] = val;
            return;
        }
        int mid = (lo + hi) / 2;
        if (index <= mid) set(2 * node, lo, mid, index, val);
        else set(2 * node + 1, mid + 1, hi, index, val);
        tree[node] = tree[2 * node] + tree[2 * node + 1];
    }

    private int sum(int node, int lo, int hi, int left, int right) {
        if (right < lo || hi < left) return 0;
        if (left <= lo && hi <= right) return tree[node];
        int mid = (lo + hi) / 2;
        return sum(2 * node, lo, mid, left, right) + sum(2 * node + 1, mid + 1, hi, left, right);
    }
}
