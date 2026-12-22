class Solution {
    public int minSubArrayLen(int target, int[] nums) {
        int start = 0;
        int sum = 0;
        int best = Integer.MAX_VALUE;
        for (int end = 0; end < nums.length; end++) {
            sum += nums[end];
            while (sum >= target) {
                best = Math.min(best, end - start + 1);
                sum -= nums[start];
                start++;
            }
        }
        return best == Integer.MAX_VALUE ? 0 : best;
    }
}
