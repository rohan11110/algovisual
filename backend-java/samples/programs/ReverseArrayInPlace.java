import java.util.Arrays;

public class ReverseArrayInPlace {
    public static void main(String[] args) {
        char[] s = "racecar!".toCharArray();
        int i = 0, j = s.length - 1;
        while (i < j) {
            char t = s[i];
            s[i] = s[j];
            s[j] = t;
            i++;
            j--;
        }
        System.out.println(Arrays.toString(s));
    }
}
