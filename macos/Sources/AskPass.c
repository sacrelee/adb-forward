// OpenSSH invokes this helper only for interactive prompts. The anonymous pipe
// inherited as stdin carries one line, never a password in argv or environment.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int confirm_host(const char *prompt) {
    const char *prefix = " key fingerprint is";
    const char *hash = strstr(prompt, prefix);
    if (!hash || !strstr(prompt, "Are you sure you want to continue connecting")) return 1;
    hash += strlen(prefix);
    if (*hash == ':') hash++;
    if (strncmp(hash, " SHA256:", 8)) return 1;
    hash += 8;
    if (strspn(hash, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/") != 43 ||
        (hash[43] != '.' && hash[43] != '\n')) return 1;
    char fingerprint[51];
    snprintf(fingerprint, sizeof fingerprint, "SHA256:%.43s", hash);
    const char *approved = getenv("ADBFORWARD_APPROVED_KEY");
    if (approved && !strcmp(approved, fingerprint)) {
        // OpenSSH checks the fingerprint itself as well.
        return puts(fingerprint) < 0;
    }
    fprintf(stderr, "ADBForward: host fingerprint %s\n", fingerprint);
    puts("no");
    return 0;
}

int main(int argc, char **argv) {
    if (argc != 2) return 1;
    const char *kind = getenv("SSH_ASKPASS_PROMPT");
    if (kind && strcmp(kind, "confirm")) return 1;
    const char *prefix = "The authenticity of host ";
    if (!strncmp(argv[1], prefix, strlen(prefix))) return confirm_host(argv[1]);
    if (kind) return 1;
    if (!strcasestr(argv[1], "password") || strcasestr(argv[1], "new password")) return 1;
    fputs("ADBForward: password requested\n", stderr);
    char input[1026];
    if (!fgets(input, sizeof input, stdin) || !strchr(input, '\n')) return 1;
    return fputs(input, stdout) < 0;
}
