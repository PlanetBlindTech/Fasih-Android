# On a computer: make; make test. For phones: see build_android.sh
CXX ?= g++
FLAGS = -std=c++17 -O3 -fno-math-errno -ffp-contract=off -Wall -Wextra -fPIC -Iinclude -Isrc $(EXTRA)
B ?= build
# the text rules of Phonon (text_rules/, Rust): make RULES= leaves them out
RT ?= $(abspath $(B))/rt
RULES ?= $(RT)/release/libtext_rules.a
ifneq ($(RULES),)
FLAGS += -DFN_TEXT_RULES
LIBS = $(RULES) -ldl
endif
OBJ = $(patsubst src/%.cpp,$(B)/%.o,$(wildcard src/*.cpp)) $(patsubst espeak/src/%.c,$(B)/es_%.o,$(wildcard espeak/src/*.c)) $(B)/es_english.o
ES = $(CC) -std=gnu11 -O2 -fPIC -w -Iespeak -Iespeak/src $(EXTRA) $(ESEXTRA)
all: $(B)/fnsay
$(B)/kernels_avx2.o: FLAGS += -mavx2 -mfma -mf16c
$(B)/%.o: src/%.cpp $(wildcard src/*.h) include/fasih_neural.h
	@mkdir -p $(B)
	$(CXX) $(FLAGS) -c $< -o $@
$(B)/es_%.o: espeak/src/%.c
	@mkdir -p $(B)
	$(ES) -c $< -o $@
$(B)/es_english.o: espeak/english.c
	@mkdir -p $(B)
	$(ES) -c $< -o $@
$(B)/fnsay: tools/fnsay.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/test: test/test.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/voices_test: test/voices_test.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/fnids: tools/fnids.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/phsay: tools/phsay.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/tinysay: tools/tinysay.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/phonon_cmp: FLAGS += -mavx2 -mfma -mf16c
$(B)/phonon_cmp: test/phonon_cmp.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(B)/phonon_test: FLAGS += $(if $(filter x86_64,$(shell uname -m)),-mavx2 -mfma -mf16c)
$(B)/phonon_test: test/phonon_test.cpp $(OBJ) $(RULES)
	$(CXX) $(FLAGS) $(filter %.cpp %.o,$^) $(LIBS) -o $@ -lpthread
$(RT)/release/libtext_rules.a: $(shell find text_rules/src -name '*.rs')
	cd text_rules && CARGO_TARGET_DIR=$(RT) cargo build --release
