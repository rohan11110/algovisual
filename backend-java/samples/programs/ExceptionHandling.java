public class ExceptionHandling {
    static class InsufficientFunds extends Exception {
        InsufficientFunds(String msg) {
            super(msg);
        }
    }

    static int balance = 100;

    static void withdraw(int amount) throws InsufficientFunds {
        if (amount > balance) {
            throw new InsufficientFunds("need " + amount);
        }
        balance -= amount;
    }

    static int divide(int a, int b) {
        return a / b;
    }

    public static void main(String[] args) {
        try {
            withdraw(30);
            withdraw(200);
        } catch (InsufficientFunds e) {
            System.out.println("caught " + e.getMessage());
        } finally {
            System.out.println("balance " + balance);
        }
        try {
            divide(1, 0);
        } catch (ArithmeticException e) {
            System.out.println("arith " + e.getMessage());
        }
    }
}
