class Solution {
    public List<Integer> countSmaller(int[] nums) {
        int[] sorted = nums.clone();
        Arrays.sort(sorted);
        int[] bit = new int[nums.length + 1];
        Integer[] out = new Integer[nums.length];
        for (int i = nums.length - 1; i >= 0; i--) {
            int rank = Arrays.binarySearch(sorted, nums[i]) + 1;
            int smaller = 0;
            for (int k = rank - 1; k > 0; k -= k & -k) {
                smaller += bit[k];
            }
            out[i] = smaller;
            for (int k = rank; k < bit.length; k += k & -k) {
                bit[k]++;
            }
        }
        return Arrays.asList(out);
    }
}
