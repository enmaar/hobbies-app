# Synthetic history-import fixtures (P7-08p, D485)

Every title, author, id and account value here is INVENTED for tests. No real export of anyone's account is ever
committed (rule 16). Read by the unit tests (`app/src/test/.../importx/`) and the Hobbies Test hook `test_p708`.
The `*-MARKER` texts sit in columns/blocks the readers must never read (review text, private notes, account name):
tests check they never reach a row.
