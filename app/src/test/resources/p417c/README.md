Synthetic private-box copies (container format 1, no key age) made by the P4-12b/P4-15 code on `integration` b587baf,
before P4-17c. One test record (`test.marker`), test environment, fake phone key. Run 1 is under the first recovery
code, run 2 under the second (a rotation). `codes.txt`: the two synthetic codes, then the two key ids. Nothing real.
Used by `KeyAgeTest` to prove old copies still open and restore as before (P4-17c, D168).
