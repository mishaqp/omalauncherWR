#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#define DIR_FLAGS (O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC | O_RDONLY)
#define FAILED 74
#define PROBE_ARCH 81
#define PROBE_ANDROID 82
#define SHELL_EXIT_LITERAL(code) "exit " #code
#define SHELL_EXIT(code) SHELL_EXIT_LITERAL(code)

static int files, arch, lease;
static struct stat owner, started;

static bool authorized(void) {
    struct stat s;
    return fstat(lease, &s) == 0 && s.st_nlink == 1;
}

static bool connected(void) {
    struct pollfd input = { .fd = STDIN_FILENO };
    return poll(&input, 1, 0) == 0;
}

static bool present(void) {
    return authorized() && connected();
}

static int directory(int parent, const char *path, bool create) {
    char copy[PATH_MAX];
    if (!path || !*path || strlen(path) >= sizeof copy) return -1;
    strcpy(copy, path);
    int dir = openat(parent, ".", DIR_FLAGS);
    char *rest = copy, *name;
    while ((name = strsep(&rest, "/"))) {
        if (!*name || !strcmp(name, "..") || !strcmp(name, ".")) {
            close(dir);
            return -1;
        }
        int next = openat(dir, name, DIR_FLAGS);
        if (next < 0 && errno == ENOENT && create && mkdirat(dir, name, 0700) == 0) {
            next = openat(dir, name, DIR_FLAGS);
            if (next >= 0 && fchown(next, owner.st_uid, owner.st_gid)) {
                close(next);
                next = -1;
            }
        }
        close(dir);
        if (next < 0) return -1;
        dir = next;
    }
    return dir;
}

static void fd_path(int fd, char path[64]) {
    snprintf(path, 64, "/proc/self/fd/%d", fd);
}

static void mount_in_arch(const char *src, const char *target, bool recursive) {
    if (*target != '/') _exit(FAILED);
    int fd = directory(arch, target + 1, true);
    if (fd < 0) _exit(FAILED);
    char dest[64];
    fd_path(fd, dest);
    if (src) {
        if (mount(src, dest, NULL, MS_BIND | (recursive ? MS_REC : 0), NULL)) _exit(FAILED);
    } else if (mount("proc", dest, "proc", MS_NOSUID | MS_NODEV | MS_NOEXEC, NULL)) {
        _exit(FAILED);
    }
    close(fd);
}

static void bind_files(const char *source, const char *target) {
    int fd = directory(files, source, false);
    struct stat s;
    if (fd < 0 || fstat(fd, &s) || s.st_uid != owner.st_uid) _exit(FAILED);
    char origin[64];
    fd_path(fd, origin);
    mount_in_arch(origin, target, false);
    close(fd);
}

static void mount_proot_links(const char *files_path) {
    int links = directory(arch, "var/lib/proot/l2s", false);
    if (links < 0) {
        if (errno != ENOENT) _exit(FAILED);
        return;
    }
    char target[PATH_MAX], origin[64];
    fd_path(links, origin);
    int n = snprintf(target, sizeof target, "%s/arch/var/lib/proot/l2s", files_path);
    if (n <= 0 || (size_t)n >= sizeof target) _exit(FAILED);
    mount_in_arch(origin, target, false);
    close(links);
}

static int same_directory_in_namespace(int previous, int current) {
    struct stat before, after;
    if (current < 0 || fstat(previous, &before) || fstat(current, &after) ||
        before.st_dev != after.st_dev || before.st_ino != after.st_ino) _exit(FAILED);
    close(previous);
    return current;
}

static void mount_guest(const char *files_path, int count, char **pairs) {
    if (unshare(CLONE_NEWNS) || mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL)) _exit(FAILED);
    files = same_directory_in_namespace(files, open(files_path, DIR_FLAGS));
    arch = same_directory_in_namespace(arch, directory(files, "arch", false));
    mount_proot_links(files_path);
    mount_in_arch(NULL, "/proc", false);
    mount_in_arch("/sys", "/sys", false);
    mount_in_arch("/dev", "/dev", true);
    mount_in_arch("/system", "/system", true);
    mount_in_arch("/apex", "/apex", true);
    if (access("/linkerconfig", F_OK) == 0) mount_in_arch("/linkerconfig", "/linkerconfig", true);
    if (access("/vendor", F_OK) == 0) mount_in_arch("/vendor", "/vendor", true);
    bind_files("tmp", "/tmp");
    bind_files("xdg", "/run/user/0");
    for (int i = 0; i < count; ++i) {
        const char *target = pairs[2*i], *source = pairs[2*i+1];
        if (!strcmp(target, "/sdcard")) {
            if (strncmp(source, "/storage/emulated/", 18)) _exit(FAILED);
            mount_in_arch(source, target, false);
        } else {
            if (strncmp(target, "/root/.", 7)) _exit(FAILED);
            bind_files(source, target);
        }
    }
}

static int verify_shell(char **env) {
    pid_t pid = fork();
    if (pid < 0) return FAILED;
    if (!pid) {
        int sink = open("/dev/null", O_RDWR | O_CLOEXEC);
        if (sink < 0 || dup2(sink, STDIN_FILENO) < 0 || dup2(sink, STDOUT_FILENO) < 0) _exit(FAILED);
        char *const args[] = {
            "sh", "-c",
            "[ \"$(/usr/bin/id -u)\" = 0 ] || exit 1; "
            "services=$(/system/bin/cmd -l) && [ -n \"$services\" ] || " SHELL_EXIT(PROBE_ANDROID),
            NULL,
        };
        execve("/bin/sh", args, env);
        _exit(FAILED);
    }
    int status;
    pid_t result;
    do { result = waitpid(pid, &status, 0); } while (result < 0 && errno == EINTR);
    return result == pid && WIFEXITED(status) ? WEXITSTATUS(status) : FAILED;
}

static void enter(const char *files_path, bool probe, char *script, int count, char **pairs) {
    if (getpid() != 1 || prctl(PR_SET_PDEATHSIG, SIGKILL) || !present()) _exit(FAILED);
    mount_guest(files_path, count, pairs);
    struct stat before, after;
    if (fstat(arch, &before) || fchdir(arch) || chroot(".") || chdir("/root") ||
        stat("/", &after) || after.st_dev != before.st_dev || after.st_ino != before.st_ino ||
        geteuid() || access("/bin/sh", X_OK) || !present()) _exit(FAILED);
    if (access("/system/bin/cmd", X_OK)) _exit(probe ? PROBE_ANDROID : FAILED);
    int check = verify_shell(pairs + 2 * count);
    if (probe && check == PROBE_ANDROID) _exit(PROBE_ANDROID);
    if (check || !present()) _exit(FAILED);
    if (write(STDOUT_FILENO, "OML-ETA-ROOT\n", 13) != 13) _exit(FAILED);
    if (probe) _exit(0);
    unsigned char go;
    if (read(STDIN_FILENO, &go, 1) != 1 || go != 1 || !present()) _exit(FAILED);
    close(arch);
    close(files);
    close(lease);
    pid_t agent = fork();
    if (agent < 0) _exit(FAILED);
    if (!agent) {
        char *const argv[] = { "sh", "-c", script, NULL };
        execve("/bin/sh", argv, pairs + 2 * count);
        _exit(FAILED);
    }
    int status;
    for (;;) {
        pid_t finished = waitpid(-1, &status, 0);
        if (finished == agent) _exit(WIFEXITED(status) ? WEXITSTATUS(status) : FAILED);
        if (finished < 0 && errno != EINTR) _exit(FAILED);
    }
}

static bool repair_failed;

static void restore_owner(int fd) {
    struct stat s;
    if (fstat(fd, &s) || s.st_uid || s.st_dev != owner.st_dev ||
        !(S_ISDIR(s.st_mode) || (S_ISREG(s.st_mode) && s.st_nlink == 1))) return;
    if (s.st_ctim.tv_sec < started.st_ctim.tv_sec || (s.st_ctim.tv_sec == started.st_ctim.tv_sec &&
        s.st_ctim.tv_nsec < started.st_ctim.tv_nsec)) return;
    if (fchown(fd, owner.st_uid, owner.st_gid)) repair_failed = true;
}

static void restore_tree(int fd, int depth) {
    if (fd < 0) {
        if (errno == EACCES || errno == EPERM || errno == EIO) repair_failed = true;
        return;
    }
    restore_owner(fd);
    DIR *dir = fdopendir(fd);
    if (!dir) { close(fd); repair_failed = true; return; }
    struct dirent *entry;
    while ((entry = readdir(dir))) {
        if (!strcmp(entry->d_name, ".") || !strcmp(entry->d_name, "..")) continue;
        struct stat st;
        if (fstatat(fd, entry->d_name, &st, AT_SYMLINK_NOFOLLOW) || st.st_dev != owner.st_dev) continue;
        if (S_ISDIR(st.st_mode) && depth) {
            restore_tree(openat(fd, entry->d_name, DIR_FLAGS), depth - 1);
        } else if (S_ISREG(st.st_mode) && st.st_uid == 0 && st.st_nlink == 1) {
            int target = openat(fd, entry->d_name, O_RDONLY | O_NONBLOCK | O_CLOEXEC | O_NOFOLLOW);
            if (target >= 0) {
                restore_owner(target);
                close(target);
            } else if (errno == EACCES || errno == EPERM || errno == EIO) repair_failed = true;
        }
    }
    closedir(dir);
}

static void restore_files(void) {
    const char *data[] = { "widgets", "style", "home", "themes", "backgrounds", "omarchy", "tmp", "xdg", NULL };
    for (int i = 0; data[i]; ++i) restore_tree(directory(files, data[i], false), 32);
    const char *parents[] = { "root", "root/.local", "root/.local/state", "root/.local/share", "root/.config", NULL };
    for (int i = 0; parents[i]; ++i) {
        int fd = directory(arch, parents[i], false);
        if (fd >= 0) { restore_owner(fd); close(fd); }
    }
    const char *state[] = {
        "root/.local/state/omalauncher", "root/.codex", "root/.qwen",
        "root/.local/share/opencode", "root/.local/state/opencode",
        "root/.config/opencode", "root/.config/omalauncher", "root/.config/mise", NULL,
    };
    for (int i = 0; state[i]; ++i) restore_tree(directory(arch, state[i], false), 32);
}

static void finish_repair(int marker, const char *name) {
    repair_failed = false;
    restore_files();
    if (!repair_failed) unlinkat(files, name, 0);
    close(marker);
}

static void recover_repairs(const char *prefix) {
    int fd = openat(files, ".", DIR_FLAGS);
    if (fd < 0) return;
    DIR *dir = fdopendir(fd);
    if (!dir) { close(fd); return; }
    struct dirent *entry;
    while ((entry = readdir(dir))) {
        if (strncmp(entry->d_name, prefix, strlen(prefix))) continue;
        int marker = openat(files, entry->d_name, O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
        if (marker < 0) continue;
        if (flock(marker, LOCK_EX | LOCK_NB) || fstat(marker, &started) || !S_ISREG(started.st_mode) ||
            started.st_uid != 0 || started.st_size || started.st_nlink != 1) {
            close(marker);
            continue;
        }
        finish_repair(marker, entry->d_name);
    }
    closedir(dir);
}

int main(int argc, char **argv) {
    if (argc < 7 || getuid() || geteuid() || strchr(argv[2], '/') || strncmp(argv[2], "eta-root-", 9)) return FAILED;
    bool probe = !strcmp(argv[3], "check");
    if (!probe && strcmp(argv[3], "start")) return FAILED;
    int count = atoi(argv[5]);
    if (count < 0 || count > 16 || argc < 7 + 2 * count) return FAILED;
    files = open(argv[1], DIR_FLAGS);
    if (files < 0 || fstat(files, &owner) || owner.st_uid < 10000) return FAILED;
    arch = directory(files, "arch", false);
    lease = openat(files, argv[2], O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    struct stat root;
    if (arch < 0 || fstat(arch, &root) || root.st_uid != owner.st_uid ||
        lease < 0 || fstat(lease, &started) || !S_ISREG(started.st_mode) || started.st_uid != owner.st_uid || !present()) return FAILED;
    if (unshare(CLONE_NEWPID)) return probe ? PROBE_ARCH : FAILED;
    char prefix[96], name[NAME_MAX + 1];
    snprintf(prefix, sizeof prefix, ".eta-repair-%llu-%llu-", (unsigned long long)root.st_dev, (unsigned long long)root.st_ino);
    recover_repairs(prefix);
    int marker = -1;
    if (!probe) {
        if (snprintf(name, sizeof name, "%s%s", prefix, argv[2]) >= (int)sizeof name) return FAILED;
        marker = openat(files, name, O_CREAT | O_EXCL | O_RDWR | O_NOFOLLOW | O_CLOEXEC, 0600);
        if (marker < 0 || flock(marker, LOCK_EX | LOCK_NB) || fstat(marker, &started)) return FAILED;
    }
    pid_t init = fork();
    if (init < 0) return FAILED;
    if (!init) {
        if (marker >= 0) close(marker);
        enter(argv[1], probe, argv[4], count, argv + 6);
    }
    int status, eof_grace = 13;
    for (;;) {
        pid_t result = waitpid(init, &status, WNOHANG);
        if (result == init) break;
        if (result < 0 && errno != EINTR) return FAILED;
        if (!authorized() || (!connected() && --eof_grace < 0)) {
            if (kill(init, SIGKILL) && errno != ESRCH) return FAILED;
            do { result = waitpid(init, &status, 0); } while (result < 0 && errno == EINTR);
            if (result != init) return FAILED;
            break;
        }
        usleep(50000);
    }
    if (marker >= 0) finish_repair(marker, name);
    if (probe && WIFEXITED(status) && WEXITSTATUS(status) == FAILED) return PROBE_ARCH;
    return WIFEXITED(status) ? WEXITSTATUS(status) : FAILED;
}
