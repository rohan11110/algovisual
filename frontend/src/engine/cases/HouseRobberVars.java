class Solution {
    public int rob(int[] nums) {
        int prev = 0, cur = 0;
        for (int n : nums) {
            int t = Math.max(cur, prev + n);
            prev = cur;
            cur = t;
        }
        return cur;
    }
}
