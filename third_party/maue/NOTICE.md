# MAUE-Miner: not distributed

MAUE-Miner is published at <https://github.com/wuc567/Pattern-Mining>, which carries
no licence. During development this project used a line-by-line Java port of that
code for a same-language timing comparison. A port is a derived work, so it is not
distributed with this repository, and `--baseline maue-java` refuses to run.

The authors' datasets `SDB2` to `SDB8` are not stored here either:
`bash datasets/fetch_upstream.sh` downloads them from the authors' repository and
converts them. MAUE-Miner is the work of its authors; cite the original publication
for the method.
