import java.util.ArrayDeque;
import java.util.Deque;

// A Deque used only at one end is a stack.
public class BracketCheck {
    static boolean balanced(String s) {
        Deque<Character> d = new ArrayDeque<>();
        for (char c : s.toCharArray()) {
            if (c == '(' || c == '[' || c == '{') {
                d.push(c);
            } else {
                if (d.isEmpty()) {
                    return false;
                }
                char open = d.pop();
                if ((c == ')' && open != '(') || (c == ']' && open != '[') || (c == '}' && open != '{')) {
                    return false;
                }
            }
        }
        return d.isEmpty();
    }

    public static void main(String[] args) {
        System.out.println(balanced("{[()]}()"));
    }
}
