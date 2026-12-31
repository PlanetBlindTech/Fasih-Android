#include "tashkeel/cpu_check.hpp"
#include "tashkeel/diacritizer.hpp"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <climits>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <new>
#include <sstream>
#include <string>
#include <system_error>
#include <thread>
#include <utility>
#include <vector>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <fcntl.h>
#include <io.h>
#endif

namespace {

namespace fs = std::filesystem;

// Arguments are UTF-8 everywhere; on Windows the name goes to the system as UTF-16.
fs::path to_path(const std::string& utf8) {
#ifdef _WIN32
    const int n = MultiByteToWideChar(CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
    std::wstring w(static_cast<size_t>(std::max(n, 0)), L'\0');
    if (n > 0) MultiByteToWideChar(CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), &w[0], n);
    return fs::path(w);
#else
    return fs::path(utf8);
#endif
}

// Next line of a file opened in binary mode. Text mode of Windows would stop at a 0x1A byte in the middle of the text;
// it also turns "\r\n" into "\n", which is done here.
bool next_line(std::istream& in, std::string& line) {
    if (!std::getline(in, line)) return false;
#ifdef _WIN32
    if (!in.eof() && !line.empty() && line.back() == '\r') line.pop_back();
#endif
    return true;
}

bool parse_int(const std::string& s, long long lo, long long hi, long long& v) {
    if (s.empty()) return false;
    char* end = nullptr;
    errno = 0;
    v = std::strtoll(s.c_str(), &end, 10);
    return errno == 0 && end == s.c_str() + s.size() && v >= lo && v <= hi;
}

int fail(const std::string& msg) {
    std::cerr << msg << "\n";
    return 1;
}

int write_failed(const std::string& name) {
    return fail("Failed to write " + (name.empty() ? std::string("the output") : name) + " (disk full?)");
}

void print_usage(const std::string& exe) {
    std::cerr << "Usage:\n"
              << "  " << exe << " <model.tash> [--text \"...\"] [--preserve-diac]\n"
              << "  " << exe << " <model.tash> --bench <file.txt> [--iters N] [--threads N]\n"
              << "  " << exe << " <model.tash> --file <in.txt> [--out <out.txt>] [--threads N] [--preserve-diac]\n"
              << "  " << exe << " <model.tash> --unpack <out.tash>   (larger file, loads almost instantly)\n"
              << "  " << exe << " <model.tash> --dump-v9 <gold.txt> <out_dump.bin>\n"
              << "  " << exe << " <model.tash> --dump-core2 <gold.txt> <out_prefix> [--threads N]\n";
}

BARQ_KEEP_OUT_OF_LINE int run(const std::vector<std::string>& args) {
    const std::string exe = args.empty() ? std::string("barq") : args[0];
    if (args.size() < 2) {
        print_usage(exe);
        return 1;
    }

    const std::string& model_path = args[1];
    std::string mode = "stdin";
    std::string text_arg;
    std::string file_arg;
    std::string out_arg;
    int iters = 10;
    int threads = 1;
    bool preserve = false;
    std::vector<std::pair<uint32_t, int32_t>> new_weights;

    for (size_t i = 2; i < args.size(); ++i) {
        const std::string& a = args[i];
        size_t values = 0;
        if (a == "--text" || a == "--bench" || a == "--file" || a == "--unpack" || a == "--out" || a == "--iters" || a == "--threads") values = 1;
        else if (a == "--dump-v9" || a == "--dump-v8" || a == "--dump-core2" || a == "--set-weight") values = 2;
        else if (a != "--preserve-diac") {
            print_usage(exe);
            return fail("Unknown argument: " + a);
        }
        if (args.size() - i - 1u < values) return fail("Missing value after " + a);
        const std::string v1 = values >= 1u ? args[i + 1u] : std::string();
        const std::string v2 = values >= 2u ? args[i + 2u] : std::string();
        i += values;
        long long n1 = 0, n2 = 0;
        if (a == "--text") {
            mode = "text";
            text_arg = v1;
        } else if (a == "--bench") {
            mode = "bench";
            file_arg = v1;
        } else if (a == "--file") {
            mode = "file";
            file_arg = v1;
        } else if (a == "--dump-v9" || a == "--dump-v8") {
            mode = "dump_v9";
            file_arg = v1;
            out_arg = v2;
        } else if (a == "--dump-core2") {
            mode = "dump_core2";
            file_arg = v1;
            out_arg = v2;
        } else if (a == "--set-weight") {
            if (!parse_int(v1, 0, UINT32_MAX, n1) || !parse_int(v2, INT32_MIN, INT32_MAX, n2)) return fail("Invalid numbers after --set-weight: " + v1 + " " + v2);
            new_weights.emplace_back(static_cast<uint32_t>(n1), static_cast<int32_t>(n2));
        } else if (a == "--unpack") {
            mode = "unpack";
            out_arg = v1;
        } else if (a == "--preserve-diac") {
            preserve = true;
        } else if (a == "--out") {
            out_arg = v1;
        } else if (a == "--iters") {
            if (!parse_int(v1, 1, 1000000, n1)) return fail("Invalid number after --iters: " + v1);
            iters = static_cast<int>(n1);
        } else if (a == "--threads") {
            if (!parse_int(v1, 0, 1024, n1)) return fail("Invalid number after --threads: " + v1);
            threads = static_cast<int>(n1);
        }
    }

    if (threads == 0) {
        threads = static_cast<int>(std::thread::hardware_concurrency());
        if (threads < 1) threads = 1;
    }

    tashkeel::Diacritizer engine;
    std::string err;

    auto t0 = std::chrono::steady_clock::now();
    if (!engine.load(model_path, &err)) {
        std::cerr << "Error loading model: " << err << "\n";
        return 1;
    }
    auto t1 = std::chrono::steady_clock::now();
    double load_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();

    for (const auto& w : new_weights) {
        if (!engine.set_weight(w.first, w.second)) return fail("Unknown weight number: " + std::to_string(w.first));
    }
    engine.set_preserve_input_diac(preserve);

    if (mode == "unpack") {
        if (!engine.save_unpacked(out_arg, &err)) {
            std::cerr << err << "\n";
            return 1;
        }
        std::cout << "Unpacked model written to " << out_arg << "\n";
        return 0;
    }

    if (mode == "dump_v9") {
        std::ifstream fin(to_path(file_arg), std::ios::binary);
        if (!fin) {
            std::cerr << "Cannot open gold file: " << file_arg << "\n";
            return 1;
        }
        std::ofstream fout(to_path(out_arg), std::ios::binary);
        if (!fout) {
            std::cerr << "Cannot create dump file: " << out_arg << "\n";
            return 1;
        }
        std::vector<tashkeel::Diacritizer::V9DumpToken> toks;
        std::string line;
        uint64_t num_sent = 0;
        uint64_t num_tok = 0;
        while (next_line(fin, line)) {
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (line.empty()) continue;
            toks.clear();
            engine.dump_v9_sentence(line.data(), line.size(), toks);
            if (toks.empty()) continue;
            uint32_t w = static_cast<uint32_t>(toks.size());
            fout.write(reinterpret_cast<const char*>(&w), sizeof(w));
            fout.write(reinterpret_cast<const char*>(toks.data()), static_cast<std::streamsize>(w * sizeof(tashkeel::Diacritizer::V9DumpToken)));
            ++num_sent;
            num_tok += w;
        }
        fout.close();
        if (!fout) return write_failed(out_arg);
        std::cout << "Dumped " << num_sent << " sentences (" << num_tok << " tokens) to " << out_arg << "\n";
        return 0;
    }

    if (mode == "dump_core2") {
        std::ifstream fin(to_path(file_arg), std::ios::binary);
        if (!fin) {
            std::cerr << "Cannot open gold file: " << file_arg << "\n";
            return 1;
        }
        std::ofstream fx(to_path(out_arg + "_X.bin"), std::ios::binary);
        std::ofstream fy(to_path(out_arg + "_y.bin"), std::ios::binary);
        std::ofstream fp1(to_path(out_arg + "_p1.bin"), std::ios::binary);
        std::ofstream fgid(to_path(out_arg + "_gid.bin"), std::ios::binary);
        if (!fx || !fy || !fp1 || !fgid) {
            std::cerr << "Cannot create dump files with prefix: " << out_arg << "\n";
            return 1;
        }
        const int nthreads = std::max(1, threads);
        constexpr size_t BATCH_LINES = 16384;
        std::vector<std::string> batch;
        batch.reserve(BATCH_LINES);
        uint64_t total_sents = 0;
        uint64_t total_rows = 0;
        uint32_t global_gid_base = 0;

        auto process_batch = [&]() {
            if (batch.empty()) return;
            const int nw = std::min<int>(nthreads, static_cast<int>(batch.size()));
            struct WorkerOut {
                std::vector<tashkeel::Diacritizer::Core2DumpSample> samples;
                uint32_t local_gids = 0;
            };
            std::vector<WorkerOut> wouts(static_cast<size_t>(nw));
            std::vector<std::thread> workers;
            workers.reserve(static_cast<size_t>(nw));
            const size_t per = (batch.size() + static_cast<size_t>(nw) - 1) / static_cast<size_t>(nw);
            for (int wi = 0; wi < nw; ++wi) {
                const size_t s_idx = static_cast<size_t>(wi) * per;
                const size_t e_idx = std::min<size_t>(batch.size(), s_idx + per);
                workers.emplace_back([&, wi, s_idx, e_idx]() {
                    WorkerOut& wo = wouts[static_cast<size_t>(wi)];
                    uint32_t ngid = 0;
                    for (size_t li = s_idx; li < e_idx; ++li) {
                        engine.dump_core2_sentence(batch[li].data(), batch[li].size(), wo.samples, ngid);
                    }
                    wo.local_gids = ngid;
                });
            }
            for (auto& th : workers) th.join();

            std::vector<int8_t> x_buf;
            std::vector<uint8_t> y_buf, p1_buf;
            std::vector<uint32_t> gid_buf;
            for (int wi = 0; wi < nw; ++wi) {
                const WorkerOut& wo = wouts[static_cast<size_t>(wi)];
                const size_t nr = wo.samples.size();
                if (nr > 0) {
                    x_buf.resize(nr * tashkeel::CORE2_NUM_FEATURES);
                    y_buf.resize(nr);
                    p1_buf.resize(nr);
                    gid_buf.resize(nr);
                    for (size_t r = 0; r < nr; ++r) {
                        const auto& smp = wo.samples[r];
                        for (size_t f = 0; f < tashkeel::CORE2_NUM_FEATURES; ++f) {
                            x_buf[r * tashkeel::CORE2_NUM_FEATURES + f] = static_cast<int8_t>(smp.feat[f]);
                        }
                        y_buf[r] = smp.label;
                        p1_buf[r] = smp.p1_correct;
                        gid_buf[r] = global_gid_base + smp.group_id;
                    }
                    fx.write(reinterpret_cast<const char*>(x_buf.data()), static_cast<std::streamsize>(x_buf.size()));
                    fy.write(reinterpret_cast<const char*>(y_buf.data()), static_cast<std::streamsize>(y_buf.size()));
                    fp1.write(reinterpret_cast<const char*>(p1_buf.data()), static_cast<std::streamsize>(p1_buf.size()));
                    fgid.write(reinterpret_cast<const char*>(gid_buf.data()), static_cast<std::streamsize>(gid_buf.size() * sizeof(uint32_t)));
                    total_rows += nr;
                }
                global_gid_base += wo.local_gids;
            }
            total_sents += batch.size();
            batch.clear();
        };

        std::string line;
        while (next_line(fin, line)) {
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (line.empty()) continue;
            batch.push_back(std::move(line));
            if (batch.size() >= BATCH_LINES) process_batch();
        }
        process_batch();
        for (std::ofstream* f : {&fx, &fy, &fp1, &fgid}) {
            f->close();
            if (!*f) return write_failed(out_arg);
        }
        std::cout << "Dumped Core2 (F=" << tashkeel::CORE2_NUM_FEATURES << ") "
                  << total_sents << " sentences, " << global_gid_base << " groups, "
                  << total_rows << " rows to prefix " << out_arg << "\n";
        return 0;
    }

    if (mode == "text") {
        std::cout << engine.diacritize(text_arg) << "\n" << std::flush;
        return std::cout ? 0 : write_failed(out_arg);
    }

    if (mode == "bench") {
        std::ifstream fin(to_path(file_arg), std::ios::binary);
        if (!fin) {
            std::cerr << "Cannot open benchmark file: " << file_arg << "\n";
            return 1;
        }
        std::vector<std::string> lines;
        std::string line;
        size_t total_bytes = 0;
        size_t total_words = 0;
        while (next_line(fin, line)) {
            if (line.empty()) continue;
            total_bytes += line.size();
            std::istringstream iss(line);
            std::string w;
            while (iss >> w) ++total_words;
            lines.push_back(std::move(line));
        }

        if (threads <= 1) {
            for (const auto& l : lines) {
                volatile size_t sz = engine.diacritize(l).size();
                (void)sz;
            }
            auto b0 = std::chrono::steady_clock::now();
            for (int it = 0; it < iters; ++it) {
                for (const auto& l : lines) {
                    volatile size_t sz = engine.diacritize(l).size();
                    (void)sz;
                }
            }
            auto b1 = std::chrono::steady_clock::now();
            double sec = std::chrono::duration<double>(b1 - b0).count();
            if (sec <= 0.0) sec = 1e-9;
            double words_per_sec = (static_cast<double>(total_words) * iters) / sec;
            double mb_per_sec = (static_cast<double>(total_bytes) * iters) / (1024.0 * 1024.0 * sec);
            std::cout << "Model load: " << load_ms << " ms | Vocab: " << engine.vocab_size()
                      << " | FST nodes: " << engine.fst_nodes_count()
                      << " | OOV trees: " << (engine.has_oov_trees() ? "yes" : "no")
                      << " | Irab trees: " << (engine.has_irab_trees() ? "yes" : "no")
                      << " | Threads: 1\n"
                      << "Processed " << (total_words * iters) << " words in " << sec << " s\n"
                      << "Speed: " << static_cast<uint64_t>(words_per_sec) << " words/sec ("
                      << mb_per_sec << " MB/sec)\n";
        } else {
            std::vector<std::string> out_lines(lines.size());
            engine.diacritize_lines(lines.data(), out_lines.data(), lines.size(), threads);
            auto b0 = std::chrono::steady_clock::now();
            for (int it = 0; it < iters; ++it) {
                engine.diacritize_lines(lines.data(), out_lines.data(), lines.size(), threads);
                volatile size_t sz = out_lines.empty() ? 0 : out_lines.back().size();
                (void)sz;
            }
            auto b1 = std::chrono::steady_clock::now();
            double sec = std::chrono::duration<double>(b1 - b0).count();
            if (sec <= 0.0) sec = 1e-9;
            double words_per_sec = (static_cast<double>(total_words) * iters) / sec;
            double mb_per_sec = (static_cast<double>(total_bytes) * iters) / (1024.0 * 1024.0 * sec);
            std::cout << "Model load: " << load_ms << " ms | Vocab: " << engine.vocab_size()
                      << " | FST nodes: " << engine.fst_nodes_count()
                      << " | OOV trees: " << (engine.has_oov_trees() ? "yes" : "no")
                      << " | Irab trees: " << (engine.has_irab_trees() ? "yes" : "no")
                      << " | Threads: " << threads << "\n"
                      << "Processed " << (total_words * iters) << " words in " << sec << " s\n"
                      << "Speed: " << static_cast<uint64_t>(words_per_sec) << " words/sec ("
                      << mb_per_sec << " MB/sec)\n";
        }
        return 0;
    }

    if (mode == "file") {
        std::ios::sync_with_stdio(false);
        std::vector<char> in_io_buf(256 * 1024);
        std::vector<char> out_io_buf(256 * 1024);
        const fs::path in_path = to_path(file_arg);
        std::ifstream fin;
        fin.rdbuf()->pubsetbuf(in_io_buf.data(), static_cast<std::streamsize>(in_io_buf.size()));
        fin.open(in_path, std::ios::binary);
        if (!fin) {
            std::cerr << "Cannot open input file: " << file_arg << "\n";
            return 1;
        }
        std::ostream* os = &std::cout;
        std::ofstream fout;
        fs::path target;
        // When the input is to be overwritten, the result is written beside it and takes its place at the end.
        struct Beside {
            fs::path file;
            ~Beside() {
                std::error_code e;
                if (!file.empty()) fs::remove(file, e);
            }
        } beside;
        if (!out_arg.empty()) {
            fs::path open_path = to_path(out_arg);
            std::error_code ec;
            if (fs::is_regular_file(open_path, ec) && fs::equivalent(in_path, open_path, ec) && !ec) {
                target = fs::canonical(open_path, ec);
                if (ec) return fail("Cannot open output file: " + out_arg);
                open_path = target;
                open_path += ".barq-part";
            }
            fout.rdbuf()->pubsetbuf(out_io_buf.data(), static_cast<std::streamsize>(out_io_buf.size()));
            fout.open(open_path);
            if (!fout) {
                std::cerr << "Cannot open output file: " << out_arg << "\n";
                return 1;
            }
            if (!target.empty()) beside.file = open_path;
            os = &fout;
        }
        std::string line;
        if (threads <= 1) {
            while (*os && next_line(fin, line)) {
                *os << engine.diacritize(line) << '\n';
            }
        } else {
            constexpr size_t BATCH_LINES = 4096;
            constexpr size_t BATCH_BYTES = size_t(4) << 20;
            std::vector<std::string> in_batch;
            std::vector<std::string> out_batch;
            in_batch.reserve(BATCH_LINES);
            size_t bytes = 0;
            auto flush_batch = [&]() {
                if (in_batch.empty()) return;
                out_batch.resize(in_batch.size());
                engine.diacritize_lines(in_batch.data(), out_batch.data(), in_batch.size(), threads);
                for (const auto& ol : out_batch) *os << ol << '\n';
                in_batch.clear();
                bytes = 0;
            };
            while (*os && next_line(fin, line)) {
                bytes += line.size();
                in_batch.push_back(std::move(line));
                if (in_batch.size() >= BATCH_LINES || bytes >= BATCH_BYTES) flush_batch();
            }
            flush_batch();
        }
        if (fin.bad()) return fail("Failed to read " + file_arg);
        if (os == &fout) fout.close();
        else os->flush();
        if (!*os) return write_failed(out_arg);
        if (!target.empty()) {
            fin.close();
            std::error_code ec;
            const fs::perms mode_bits = fs::status(target, ec).permissions();
            if (!ec) fs::permissions(beside.file, mode_bits, ec);
            fs::rename(beside.file, target, ec);
            if (ec) return write_failed(out_arg);
            beside.file.clear();
        }
        return 0;
    }

#ifdef _WIN32
    // Files and pipes are read as they are; at the keyboard Ctrl+Z still ends the input.
    if (!_isatty(_fileno(stdin))) (void)_setmode(_fileno(stdin), _O_BINARY);
#endif
    std::ios::sync_with_stdio(false);
    std::string line;
    while (std::cout && next_line(std::cin, line)) {
        std::cout << engine.diacritize(line) << '\n';
    }
    std::cout.flush();
    return std::cout ? 0 : write_failed(std::string());
}

#ifdef _WIN32
std::string utf8_of(const wchar_t* w) {
    const int len = WideCharToMultiByte(CP_UTF8, 0, w, -1, nullptr, 0, nullptr, nullptr);
    std::string a(static_cast<size_t>(std::max(len, 1)), '\0');
    WideCharToMultiByte(CP_UTF8, 0, w, -1, &a[0], len, nullptr, nullptr);
    a.pop_back();
    return a;
}
#endif

// argv in the code page of a Windows system cannot hold every name, so the arguments are taken as UTF-16 there: from
// wmain, or with MinGW, which only starts main, from the command line (shell32 takes 5 ms to load).
#if defined(_WIN32) && defined(_MSC_VER)
using ArgChar = wchar_t;
#else
using ArgChar = char;
#endif

BARQ_KEEP_OUT_OF_LINE int guarded_run(int argc, ArgChar** argv) {
    try {
        std::vector<std::string> args;
#if defined(_WIN32) && defined(_MSC_VER)
        for (int i = 0; i < argc; ++i) args.push_back(utf8_of(argv[i]));
#else
#ifdef _WIN32
        using Split = LPWSTR* (WINAPI*)(LPCWSTR, int*);
        const HMODULE shell = LoadLibraryExW(L"shell32.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        const Split split = shell ? reinterpret_cast<Split>(reinterpret_cast<void*>(GetProcAddress(shell, "CommandLineToArgvW"))) : nullptr;
        int n = 0;
        if (LPWSTR* const w = split ? split(GetCommandLineW(), &n) : nullptr) {
            for (int i = 0; i < n; ++i) args.push_back(utf8_of(w[i]));
            LocalFree(w);
        }
#endif
        if (args.empty()) args.assign(argv, argv + argc);
#endif
        return run(args);
    } catch (const std::bad_alloc&) {
        std::fputs("Out of memory\n", stderr);
    } catch (const std::exception& e) {
        std::fprintf(stderr, "Error: %s\n", e.what());
    }
    return 1;
}

} // namespace

#if defined(_WIN32) && defined(_MSC_VER)
int wmain(int argc, wchar_t** argv) {
#else
int main(int argc, char** argv) {
#endif
    if (!tashkeel::cpu_supported()) {
        std::fputs(tashkeel::cpu_message(), stderr);
        std::fputs("\n", stderr);
        return 1;
    }
    return guarded_run(argc, argv);
}
