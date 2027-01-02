#include "forge/forge_c.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pty.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

extern "C" int forge_proot_status(const char* rootfs_path) {
    if (rootfs_path == nullptr || rootfs_path[0] == '\0') {
        return -1;
    }

    struct stat st{};
    if (stat(rootfs_path, &st) != 0 || !S_ISDIR(st.st_mode)) {
        return 0;
    }

    char path_buf[512];
    int bash_len = std::snprintf(path_buf, sizeof(path_buf), "%s/bin/bash", rootfs_path);
    if (bash_len <= 0 || static_cast<size_t>(bash_len) >= sizeof(path_buf)) {
        return 1;
    }
    if (stat(path_buf, &st) != 0 || !S_ISREG(st.st_mode)) {
        return 1;
    }

    int ready_len = std::snprintf(path_buf, sizeof(path_buf), "%s/root/.apocrypha_verifier_ready", rootfs_path);
    if (ready_len > 0 && static_cast<size_t>(ready_len) < sizeof(path_buf) &&
        stat(path_buf, &st) == 0 && S_ISREG(st.st_mode)) {
        return 3;
    }

    return 2;
}

namespace {

size_t normalize_pty_chunk(const char* src, size_t len, char* dst, size_t dst_cap) noexcept {
    if (src == nullptr || dst == nullptr || dst_cap == 0u) return 0u;
    size_t out = 0u;
    for (size_t i = 0u; i < len && out + 1u < dst_cap; ++i) {
        const char c = src[i];
        if (c == '\r') {
            if (i + 1u < len && src[i + 1u] == '\n') {
                continue;
            }
            dst[out++] = '\n';
        } else if (c == '\0') {
            continue;
        } else {
            dst[out++] = c;
        }
    }
    dst[out] = '\0';
    return out;
}

pid_t spawn_with_pty(const char* const* argv,
                     const char* const* envp,
                     const char* cwd,
                     int cols,
                     int rows,
                     int* out_master_fd) noexcept {
    if (argv == nullptr || argv[0] == nullptr || out_master_fd == nullptr) {
        return -1;
    }
    struct winsize ws{};
    ws.ws_col = static_cast<unsigned short>((cols > 10 && cols < 1000) ? cols : 100);
    ws.ws_row = static_cast<unsigned short>((rows > 4 && rows < 500) ? rows : 32);
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;

    int master_fd = -1;
    pid_t pid = forkpty(&master_fd, nullptr, nullptr, &ws);
    if (pid < 0) {
        // Explicit openpty() fallback if forkpty() fails on restricted bionic configs
        int slave_fd = -1;
        if (openpty(&master_fd, &slave_fd, nullptr, nullptr, &ws) != 0) {
            return -1;
        }
        pid = fork();
        if (pid < 0) {
            close(master_fd);
            close(slave_fd);
            return -1;
        }
        if (pid == 0) {
            close(master_fd);
            setsid();
            ioctl(slave_fd, TIOCSCTTY, 0);
            dup2(slave_fd, STDIN_FILENO);
            dup2(slave_fd, STDOUT_FILENO);
            dup2(slave_fd, STDERR_FILENO);
            if (slave_fd > STDERR_FILENO) {
                close(slave_fd);
            }
        } else {
            close(slave_fd);
        }
    }

    if (pid == 0) {
        if (cwd != nullptr && cwd[0] != '\0') {
            (void)chdir(cwd);
        }
        // Reset signal handlers for clean interactive child process behavior
        signal(SIGINT, SIG_DFL);
        signal(SIGQUIT, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        signal(SIGTERM, SIG_DFL);
        if (envp != nullptr) {
            execve(argv[0], const_cast<char* const*>(argv), const_cast<char* const*>(envp));
        } else {
            execv(argv[0], const_cast<char* const*>(argv));
        }
        _exit(127);
    }

    *out_master_fd = master_fd;
    return pid;
}

} // namespace

extern "C" int forge_pty_run_stream(const char* const* argv,
                                    const char* const* envp,
                                    const char* cwd,
                                    int cols,
                                    int rows,
                                    int timeout_sec,
                                    ForgePtyOutputCb out_cb,
                                    void* user_data,
                                    char* out_buf,
                                    size_t out_cap,
                                    int* out_exit_code) {
    if (argv == nullptr || argv[0] == nullptr || argv[0][0] == '\0') {
        if (out_exit_code != nullptr) *out_exit_code = -1;
        return -1;
    }
    if (out_buf != nullptr && out_cap > 0u) {
        out_buf[0] = '\0';
    }
    if (out_exit_code != nullptr) {
        *out_exit_code = -1;
    }

    int master_fd = -1;
    const pid_t pid = spawn_with_pty(argv, envp, cwd, cols, rows, &master_fd);
    if (pid < 0 || master_fd < 0) {
        if (out_buf != nullptr && out_cap > 0u) {
            std::snprintf(out_buf, out_cap, "PTY spawn failed (errno=%d: %s)", errno, std::strerror(errno));
        }
        return -2;
    }

    // Set master fd non-blocking so poll() handles EOF, timeouts, and partial chunks cleanly.
    const int flags = fcntl(master_fd, F_GETFL, 0);
    if (flags >= 0) {
        (void)fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);
    }

    const int eff_timeout = (timeout_sec > 0) ? timeout_sec : 300;
    const auto start_tp = std::chrono::steady_clock::now();
    size_t written = 0u;
    bool timed_out = false;
    char raw_buf[4096];
    char norm_buf[4096];

    while (true) {
        const auto now_tp = std::chrono::steady_clock::now();
        const int elapsed = static_cast<int>(
            std::chrono::duration_cast<std::chrono::seconds>(now_tp - start_tp).count());
        if (elapsed >= eff_timeout) {
            timed_out = true;
            kill(pid, SIGKILL);
            break;
        }

        struct pollfd pfd{};
        pfd.fd = master_fd;
        pfd.events = POLLIN | POLLHUP | POLLERR;
        pfd.revents = 0;

        const int prc = poll(&pfd, 1, 250);
        if (prc < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (prc == 0) {
            int status = 0;
            if (waitpid(pid, &status, WNOHANG) == pid) {
                // Drain any remaining buffered bytes before closing PTY
                while (true) {
                    const ssize_t rn = read(master_fd, raw_buf, sizeof(raw_buf) - 1u);
                    if (rn <= 0) break;
                    const size_t nlen = normalize_pty_chunk(
                        raw_buf, static_cast<size_t>(rn), norm_buf, sizeof(norm_buf));
                    if (nlen > 0u) {
                        if (out_cb != nullptr) out_cb(norm_buf, user_data);
                        if (out_buf != nullptr && out_cap > 1u && written + 1u < out_cap) {
                            size_t copy_n = nlen;
                            if (written + copy_n >= out_cap - 1u) {
                                copy_n = (out_cap - 1u) - written;
                            }
                            std::memcpy(out_buf + written, norm_buf, copy_n);
                            written += copy_n;
                            out_buf[written] = '\0';
                        }
                    }
                }
                close(master_fd);
                if (out_exit_code != nullptr) {
                    *out_exit_code = WIFEXITED(status) ? WEXITSTATUS(status)
                                   : WIFSIGNALED(status) ? (128 + WTERMSIG(status))
                                   : 1;
                }
                return static_cast<int>(written);
            }
            continue;
        }

        if ((pfd.revents & POLLIN) != 0) {
            const ssize_t rn = read(master_fd, raw_buf, sizeof(raw_buf) - 1u);
            if (rn > 0) {
                const size_t nlen = normalize_pty_chunk(
                    raw_buf, static_cast<size_t>(rn), norm_buf, sizeof(norm_buf));
                if (nlen > 0u) {
                    if (out_cb != nullptr) {
                        out_cb(norm_buf, user_data);
                    }
                    if (out_buf != nullptr && out_cap > 1u && written + 1u < out_cap) {
                        size_t copy_n = nlen;
                        if (written + copy_n >= out_cap - 1u) {
                            copy_n = (out_cap - 1u) - written;
                        }
                        std::memcpy(out_buf + written, norm_buf, copy_n);
                        written += copy_n;
                        out_buf[written] = '\0';
                    }
                }
            } else if (rn == 0 || (rn < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) {
                break;
            }
        }

        if ((pfd.revents & (POLLHUP | POLLERR)) != 0 && (pfd.revents & POLLIN) == 0) {
            break;
        }
    }

    close(master_fd);

    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }

    if (timed_out) {
        if (out_exit_code != nullptr) *out_exit_code = 124;
    } else if (out_exit_code != nullptr) {
        *out_exit_code = WIFEXITED(status) ? WEXITSTATUS(status)
                       : WIFSIGNALED(status) ? (128 + WTERMSIG(status))
                       : 1;
    }
    return static_cast<int>(written);
}
