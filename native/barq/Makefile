CXX = g++
UNAME_M := $(shell uname -m)
ARCH_FLAGS := -pthread
ifeq ($(UNAME_M),x86_64)
ARCH_FLAGS += -march=x86-64-v3 -flto
endif
CXXFLAGS = -std=c++17 -O3 -Wall -Wextra -fno-rtti -ffunction-sections -fdata-sections -fPIC -fvisibility=hidden -fvisibility-inlines-hidden $(ARCH_FLAGS) -Icpp/include
LDFLAGS = -Wl,--gc-sections -Wl,--exclude-libs,ALL
HEADERS := $(wildcard cpp/include/tashkeel/*.hpp cpp/include/tashkeel/*.h cpp/include/tashkeel/*.inc)

all: build/linux/libbarq.so build/linux/barq

build/linux:
	mkdir -p build/linux

build/linux/diacritizer.o: cpp/src/diacritizer.cpp $(HEADERS) | build/linux
	$(CXX) $(CXXFLAGS) -c -o $@ $<

build/linux/libbarq.so: build/linux/diacritizer.o cpp/src/c_api.cpp $(HEADERS) | build/linux
	$(CXX) $(CXXFLAGS) -shared $(LDFLAGS) -Wl,--version-script=cpp/barq_exports.map -o $@ build/linux/diacritizer.o cpp/src/c_api.cpp

build/linux/barq: build/linux/diacritizer.o cpp/src/cli.cpp $(HEADERS) | build/linux
	$(CXX) $(CXXFLAGS) $(LDFLAGS) -o $@ build/linux/diacritizer.o cpp/src/cli.cpp

clean:
	rm -rf build build_linux build_android build_win

.PHONY: all clean
