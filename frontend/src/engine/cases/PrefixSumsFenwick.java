class Solution {
    long[] f;

    public long prefix(int[] nums, int upTo) {
        f = new long[nums.length + 1];
        for (int i = 0; i < nums.length; i++) add(i + 1, nums[i]);
        long total = 0;
        int at = upTo;
        while (at > 0) {
            total += f[at];
            at = at - low(at);
        }
        return total;
    }

    void add(int at, long by) {
        while (at < f.length) {
            f[at] += by;
            at += low(at);
        }
    }

    int low(int x) {
        return x & (-x);
    }
}
