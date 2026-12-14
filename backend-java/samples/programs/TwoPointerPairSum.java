public class TwoPointerPairSum {
    public static void main(String[] args) {
        int[] a = {1, 2, 4, 7, 11, 15};
        int target = 15;
        int left = 0;
        int right = a.length - 1;
        while (left < right) {
            int sum = a[left] + a[right];
            if (sum == target) {
                System.out.println(a[left] + " + " + a[right]);
                break;
            } else if (sum < target) {
                left++;
            } else {
                right--;
            }
        }
    }
}
