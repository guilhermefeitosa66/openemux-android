TARGET := netplay_compression_test

CORE_DIR          = ../../..
LIBRETRO_COMM_DIR = $(CORE_DIR)/libretro-common
INCDIRS  := -I$(LIBRETRO_COMM_DIR)/include -I$(CORE_DIR)


# Two peers in one process:
#  - the Android engine's codec: trans_stream.c built WITHOUT HAVE_ZLIB, so
#    trans_stream_get_zlib_*_backend() hands out the built-in DEFLATE codec;
#  - stock RetroArch's codec: trans_stream_zlib.c on the system zlib, which
#    is what a desktop RetroArch (the AppImage, a distro package) runs.
# The netplay defines come from netplay_private.h between its BEGIN/END
# markers, so the test reads the value the engine advertises.
SOURCES := \
	netplay_compression_test.c \
	$(LIBRETRO_COMM_DIR)/streams/trans_stream.c \
	$(LIBRETRO_COMM_DIR)/streams/trans_stream_pipe.c \
	$(LIBRETRO_COMM_DIR)/streams/trans_stream_deflate.c \
	$(LIBRETRO_COMM_DIR)/streams/trans_stream_zlib.c \
	$(LIBRETRO_COMM_DIR)/encodings/encoding_deflate.c \
	$(LIBRETRO_COMM_DIR)/encodings/encoding_crc32.c \
	$(LIBRETRO_COMM_DIR)/features/features_cpu.c

CFLAGS  += -std=gnu99 -O2 -Wall -Werror=implicit-function-declaration $(INCDIRS)
LDFLAGS += -lz

ifneq ($(SAN),)
   SANITIZER := $(SAN)
endif
ifneq ($(SANITIZER),)
   CFLAGS  := -fsanitize=$(SANITIZER) -fno-sanitize-recover=all -fno-omit-frame-pointer $(CFLAGS)
   LDFLAGS := -fsanitize=$(SANITIZER) $(LDFLAGS)
endif

FRAGMENTS := compression_fragment.h

# The headers the sources share, so an edit to one rebuilds the test.
HEADERS := \
	$(LIBRETRO_COMM_DIR)/include/streams/trans_stream.h \
	$(LIBRETRO_COMM_DIR)/include/encodings/deflate.h \
	$(LIBRETRO_COMM_DIR)/include/encodings/crc32.h

all: $(TARGET)

compression_fragment.h: $(CORE_DIR)/network/netplay/netplay_private.h
	sed -n '/===== BEGIN netplay compression =====/,/===== END netplay compression =====/p' $< > $@
	@grep -q NETPLAY_COMPRESSION_SUPPORTED $@ || { echo "markers missing in netplay_private.h"; rm -f $@; exit 1; }

$(TARGET): $(SOURCES) $(FRAGMENTS) $(HEADERS)
	$(CC) $(CFLAGS) -o $@ $(SOURCES) $(LDFLAGS)

check: $(TARGET)
	./$(TARGET)

clean:
	rm -f $(TARGET) $(TARGET).exe $(FRAGMENTS)

.PHONY: all check clean
