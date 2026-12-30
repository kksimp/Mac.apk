// Exercise the actual built shim, not a second implementation of its mmap logic.
// Usage: clang++ -std=c++20 test_file_mmap.cpp -o test_file_mmap
//        ./test_file_mmap /absolute/path/libmacapk-bionic-shim.dylib
#include <sys/mman.h>
#include <sys/wait.h>
#include <sys/resource.h>
#include <unistd.h>
#include <fcntl.h>
#include <dlfcn.h>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <libkern/OSCacheControl.h>

static void check(bool ok, const char* message) {
    if (!ok) { std::fprintf(stderr, "FAIL: %s (errno=%d)\n", message, errno); std::exit(1); }
}
using Map = void* (*)(void*, size_t, int, int, int, off_t);
using Protect = int (*)(void*, size_t, int);
using Unmap = int (*)(void*, size_t);

int main(int argc, char** argv) {
    check(argc == 2, "one shim path is required");
    void* library = dlopen(argv[1], RTLD_LAZY | RTLD_GLOBAL);
    if (!library) { std::fprintf(stderr, "%s\n", dlerror()); return 1; }
    auto map = reinterpret_cast<Map>(dlsym(library, "__macapk_arm64_mmap"));
    auto protect = reinterpret_cast<Protect>(dlsym(library, "__macapk_arm64_mprotect"));
    auto unmap = reinterpret_cast<Unmap>(dlsym(library, "__macapk_arm64_munmap"));
    check(map && protect && unmap, "shim exports");
    const size_t page = static_cast<size_t>(getpagesize());
    char path[] = "/tmp/macapk-file-mmap-XXXXXX";
    int fd = mkstemp(path);
    check(fd >= 0, "temporary fixture");
    int readFd = open(path, O_RDONLY);
    check(readFd >= 0, "read-only descriptor, like an installed APK library");
    check(unlink(path) == 0, "unlink owned fixture");
    std::vector<uint8_t> bytes(2 * page);
    auto words = reinterpret_cast<uint32_t*>(bytes.data());
    words[0] = 0x52800540; words[1] = 0xd65f03c0; // mov w0,#42; ret
    words[page / 4] = 0x52800a80; words[page / 4 + 1] = 0xd65f03c0; // 84
    check(write(fd, bytes.data(), bytes.size()) == static_cast<ssize_t>(bytes.size()), "fixture bytes");
    check(lseek(readFd, 123, SEEK_SET) == 123, "file position");

    void* rx = map(nullptr, page, PROT_READ | PROT_EXEC, 2, readFd, page);
    check(rx != MAP_FAILED, "private RX file mapping");
    check(reinterpret_cast<int (*)()>(rx)() == 84, "execute at a nonzero file offset");
    check(lseek(readFd, 0, SEEK_CUR) == 123, "mmap preserves the descriptor offset");
    check(unmap(rx, page) == 0, "unmap RX");

    void* rwx = map(nullptr, page, PROT_READ | PROT_WRITE | PROT_EXEC, 2, readFd, 0);
    check(rwx != MAP_FAILED, "private RWX file mapping");
    static_cast<uint8_t*>(rwx)[32] = 0x7b;
    uint8_t original = 0xff;
    check(pread(fd, &original, 1, 32) == 1 && original == 0, "private writes do not change the file");
    check(protect(rwx, page, PROT_READ | PROT_EXEC) == 0, "RWX mapping can become RX");
    sys_icache_invalidate(rwx, page);
    check(reinterpret_cast<int (*)()>(rwx)() == 42, "execute private file code");
    check(map(rwx, page, PROT_READ, 2 | 0x10, fd, page) == rwx, "MAP_FIXED replaces at the requested address");
    check(*static_cast<uint32_t*>(rwx) == words[page / 4], "replacement uses the new file offset");
    check(unmap(rwx, page) == 0, "unmap replaced range");

    errno = 0;
    check(map(nullptr, page, PROT_READ | PROT_EXEC, 2, fd, 1) == MAP_FAILED && errno == EINVAL,
          "unaligned offset remains invalid");
    check(map(nullptr, 0, PROT_READ | PROT_EXEC, 2, fd, 0) == MAP_FAILED,
          "zero length remains invalid");
    check(map(nullptr, page, PROT_READ | PROT_EXEC, 2, -1, 0) == MAP_FAILED,
          "invalid file descriptor remains invalid");

    // Keep a real file mapping: a wholly past-EOF page must fault, not silently
    // become anonymous zero-filled memory as a pread-copy workaround would do.
    void* eof = map(nullptr, 3 * page, PROT_READ | PROT_EXEC, 2, fd, 0);
    check(eof != MAP_FAILED, "mapping can extend past EOF");
    pid_t child = fork();
    check(child >= 0, "fork EOF probe");
    if (child == 0) {
        struct rlimit zero = {0, 0}; setrlimit(RLIMIT_CORE, &zero);
        signal(SIGBUS, SIG_DFL); signal(SIGSEGV, SIG_DFL);
        volatile uint8_t value = static_cast<uint8_t*>(eof)[2 * page];
        (void)value; _exit(0);
    }
    int status = 0;
    check(waitpid(child, &status, 0) == child, "wait EOF probe");
    check(WIFSIGNALED(status) && WTERMSIG(status) == SIGBUS, "past-EOF page raises SIGBUS");
    unmap(eof, 3 * page);
    close(readFd);
    close(fd);
    std::puts("PASS: executable private file mappings, offsets, COW, MAP_FIXED, errors and EOF");
}
