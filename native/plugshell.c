// SPDX-License-Identifier: GPL-3.0-only
/*
 * Gives up root for good, becomes the user of adb (number 2000) and turns into the program that is named
 * after it. A program can't do this for itself in time: Android opens the way to its services first, and
 * those go by who somebody was at that moment.
 *
 * Usage: libplugshell.so <program with its path> <its arguments>...
 */
#include <unistd.h>
#include <sys/syscall.h>
#include <asm/unistd.h>

#define SHELL 2000

int main(int argc, char **argv, char **envp)
{
	/* 32 bit ARM kept its old calls for 16 bit numbers under the short names. */
#ifdef __NR_setresuid32
	unsigned int group = SHELL;
	long groups = my_syscall2(__NR_setgroups32, 1, &group);
	long gid = my_syscall3(__NR_setresgid32, SHELL, SHELL, SHELL);
	long uid = my_syscall3(__NR_setresuid32, SHELL, SHELL, SHELL);
#else
	unsigned int group = SHELL;
	long groups = my_syscall2(__NR_setgroups, 1, &group);
	long gid = my_syscall3(__NR_setresgid, SHELL, SHELL, SHELL);
	long uid = my_syscall3(__NR_setresuid, SHELL, SHELL, SHELL);
#endif
	if (argc < 2 || groups < 0 || gid < 0 || uid < 0) return 126;
	execve(argv[1], argv + 1, envp);
	return 127;
}
