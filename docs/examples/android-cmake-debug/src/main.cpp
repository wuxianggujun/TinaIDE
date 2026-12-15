#include <cstdio>

double average(int a, int b) {
    double result = (a + b) / 2.0;
    return result;
}

int main() {
    int a = 7;
    int b = 8;
    double value = average(a, b);
    std::printf("Average: %.1f\n", value);
    return 0;
}
