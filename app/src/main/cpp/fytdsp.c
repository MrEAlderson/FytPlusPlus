/*
 * Reads registers of the head unit's sound chip (AKM AK7739) over I2C. It never writes one.
 *
 *   fytdsp /dev/i2c-4 BANK:ADDRESS...      all in hex
 *
 * Prints "BANK:ADDRESS=VALUE" for each, or "error=ERRNO" and stops at the first that fails.
 * Everything goes to stdout, because the app doesn't get to see stderr of root commands.
 *
 * com.syu.ms uses the chip at the same time. Asking for a register and reading the answer is therefore
 * one I2C transaction, as it is there, so neither can get in between the other's.
 */
#include <errno.h>
#include <fcntl.h>
#include <linux/i2c-dev.h>
#include <linux/i2c.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <unistd.h>

#define CHIP 0x1C
#define READ_BANK 0x40 /* + bank 0..3; writing would be 0xC0 */
#define BANKS 4

static int read_register(int bus, unsigned bank, unsigned address, uint8_t *value) {
    uint8_t request[3] = {(uint8_t) (READ_BANK + bank), (uint8_t) (address >> 8), (uint8_t) address};
    struct i2c_msg messages[2] = {
        {.addr = CHIP, .flags = 0, .len = sizeof request, .buf = request},
        {.addr = CHIP, .flags = I2C_M_RD, .len = 1, .buf = value},
    };
    struct i2c_rdwr_ioctl_data transfer = {.msgs = messages, .nmsgs = 2};
    return ioctl(bus, I2C_RDWR, &transfer) == 2 ? 0 : -1;
}

static int fail(int error) {
    printf("error=%d\n", error);
    return 1;
}

int main(int argc, char **argv) {
    if (argc < 3) return fail(EINVAL);
    /* A stuck bus must not keep the app's root shell waiting. */
    alarm(3);
    int bus = open(argv[1], O_RDWR | O_CLOEXEC);
    if (bus < 0) return fail(errno);
    for (int i = 2; i < argc; i++) {
        unsigned bank, address;
        if (sscanf(argv[i], "%x:%x", &bank, &address) != 2 || bank >= BANKS || address > 0xFFFF) return fail(EINVAL);
        uint8_t value = 0;
        if (read_register(bus, bank, address, &value) < 0) return fail(errno ? errno : EIO);
        printf("%x:%x=%x\n", bank, address, value);
    }
    return 0;
}
