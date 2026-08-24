// Harness quanh NOSEP.cpp cua Wu va cong su. Cac ham tinh support duoc goi
// NGUYEN VEN; harness chi nap du lieu va in ket qua. Doc mot dong moi the hien:
//   <sequence> <pattern> <mingap> <maxgap> <minlen> <maxlen>
// va in support ma NETGAP tra ve.
#include "NOSEP_core.cpp"
#include <iostream>
#include <string>
int main() {
    std::string seq, pat;
    int gmin, gmax, lmin, lmax;
    while (std::cin >> seq >> pat >> gmin >> gmax >> lmin >> lmax) {
        mingap = gmin; maxgap = gmax; minlen = lmin; maxlen = lmax;
        std::strncpy(S, seq.c_str(), N - 1);
        S[seq.size()] = '\0';
        std::cout << netGap(pat, 1000000000) << "\n";
    }
    return 0;
}
