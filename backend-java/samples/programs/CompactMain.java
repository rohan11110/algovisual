int square(int x) {
    return x * x;
}

void main() {
    int total = 0;
    for (int i = 1; i <= 3; i++) {
        total += square(i);
    }
    IO.println("total " + total);
}
