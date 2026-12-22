class Solution {
    public int singleNumber(int[] nums) {
        int left = 0;
        for (int x : nums) {
            left ^= x;
        }
        return left;
    }
}
