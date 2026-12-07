/* python3 for the app: the interpreter's own main, linked against libpython.
 * The app starts it from its native-library folder (the only place Android lets an app run a program),
 * with PYTHONHOME pointing at the standard library it unpacked and LD_LIBRARY_PATH at that folder. */
#include <Python.h>

int main(int argc, char **argv) {
    return Py_BytesMain(argc, argv);
}
