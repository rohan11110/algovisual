import java.util.Arrays;

public class MergeSort {
    static void sort(int[] a, int lo, int hi, int[] tmp) {
        if (hi - lo < 1) return;
        int mid = (lo + hi) / 2;
        sort(a, lo, mid, tmp);
        sort(a, mid + 1, hi, tmp);
        int i = lo, j = mid + 1, k = lo;
        while (i <= mid && j <= hi) {
            if (a[i] <= a[j]) tmp[k++] = a[i++];
            else tmp[k++] = a[j++];
        }
        while (i <= mid) tmp[k++] = a[i++];
        while (j <= hi) tmp[k++] = a[j++];
        for (k = lo; k <= hi; k++) a[k] = tmp[k];
    }

    public static void main(String[] args) {
        int[] a = {38, 27, 43, 3, 9, 82, 10};
        sort(a, 0, a.length - 1, new int[a.length]);
        System.out.println(Arrays.toString(a));
    }
}
