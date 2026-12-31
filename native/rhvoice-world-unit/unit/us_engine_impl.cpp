#include <random>
#include <atomic>
#include <chrono>
#include <thread>
#include <cstdio>
/* Fasih unit-selection backend for RHVoice.
   Copyright (C) 2026 Riad Assoum.  GPL-2.0-or-later, like RHVoice. */
#include <cmath>
#include <stdexcept>
#include <map>
#include <mutex>
#include <vector>
#include <functional>
#include "core/us_engine_impl.hpp"
#include "core/us_core.hpp"
#include "core/voice.hpp"
#include "core/path.hpp"
#include "core/item.hpp"
#include "core/relation.hpp"
#include "core/utterance.hpp"
#include "sonic.h"
#ifdef FASIH_US_VOCODER
#include "core/us_vocoder.hpp"
#include <cstdlib>
#include <sys/stat.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <dlfcn.h>
#endif
#else
#include <cstdlib>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <sys/stat.h>
#endif
#endif

namespace RHVoice
{
  namespace
  {
    std::mutex cache_mutex;
    struct shared_voice { std::shared_ptr<const fasih_us::voice> v; int engines=0; };   // engines: how many can speak with it
    std::map<std::string,shared_voice> cache;

    // 2.2: UTF-16 on Windows (a user name in Arabic), as the core opens its files
    bool exists(const std::string& p)
    {
#ifdef _WIN32
      int n=MultiByteToWideChar(CP_UTF8,0,p.c_str(),-1,nullptr,0);
      std::wstring w(n>0?n:1,0); if(n>0) MultiByteToWideChar(CP_UTF8,0,p.c_str(),-1,&w[0],n);
      return GetFileAttributesW(w.c_str())!=INVALID_FILE_ATTRIBUTES;
#else
      struct stat st; return stat(p.c_str(),&st)==0;
#endif
    }

    // 2.2: Sonic owned, so a stop or an exception never leaks the stream
    struct sonic_owner
    {
      sonicStream s{nullptr};
      ~sonic_owner(){ if(s) sonicDestroyStream(s); }
    };

#ifdef FASIH_US_VOCODER

    // the vocoder folder: FASIH_VOCODER_DIR (tests), else the fasihVocoder add-on installed with the first
    // premium voice (addons/fasihVocoder/vocoder), else a "vocoder" folder inside Fasih itself.
    // The library sits in addons/<fasih>/synthDrivers/fasih/lib/x64.
    std::string vocoder_dir(std::string& ort)
    {
      if(const char* d=std::getenv("FASIH_VOCODER_DIR"))
        { const char* o=std::getenv("FASIH_ORT_LIB"); ort=o?o:""; return d; }
      std::string here;
#ifdef _WIN32
      const char sep='\\'; const char* lib="fasih_ort.dll";
      HMODULE m=nullptr;
      if(GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS|GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,(LPCWSTR)&vocoder_dir,&m))
        {
          wchar_t buf[2048]; DWORD n=GetModuleFileNameW(m,buf,2048);
          int len=WideCharToMultiByte(CP_UTF8,0,buf,int(n),nullptr,0,nullptr,nullptr);
          here.assign(len,0); WideCharToMultiByte(CP_UTF8,0,buf,int(n),&here[0],len,nullptr,nullptr);
        }
#else
      const char sep='/'; const char* lib="libfasih_ort.so";
      Dl_info info;
      if(dladdr((void*)&vocoder_dir,&info)&&info.dli_fname) here=info.dli_fname;
#endif
      auto up=[&](std::string p,int k)->std::string{ for(int i=0;i<k;++i){ size_t s=p.find_last_of("\\/"); if(s==std::string::npos) return ""; p.resize(s);} return p; };
      std::string driver=up(here,3), addons=up(here,6);
      for(const std::string& d: {addons.empty()?std::string():addons+sep+"fasihVocoder"+sep+"vocoder", driver.empty()?std::string():driver+sep+"vocoder"})
        if(!d.empty()&&exists(d+sep+"vocos_core.onnx")){ ort=d+sep+lib; return d; }
      return "";
    }
#endif

    // Fasih Android 1.2: the improvements of the voices are on unless the voice's folder has this file (the app's switch)
    bool improvements_wanted(const std::string& dir)
    {
      return !exists(dir+"/improvements.off");
    }

    // Fasih Android 1.2: the engines of a voice share it, and none keeps it while it is not speaking: when the switch
    // changes, the voice opened the old way is let go at once, not when every idle engine has spoken again
    std::shared_ptr<const fasih_us::voice> open_db(const std::string& dir)
    {
      std::lock_guard<std::mutex> lock(cache_mutex);
      const bool improved=improvements_wanted(dir);
      shared_voice& s=cache[dir];
      if(!s.v||s.v->improvements()!=improved)
        {
          try { s.v=std::make_shared<const fasih_us::voice>(dir,improved); }
          catch(...) { if(!s.v) throw; }         // it cannot be opened now: it goes on as it was
        }
      return s.v;
    }

    void hold_db(const std::string& dir)
    {
      std::lock_guard<std::mutex> lock(cache_mutex);
      ++cache[dir].engines;
    }

    void release_db(const std::string& dir)
    {
      std::lock_guard<std::mutex> lock(cache_mutex);
      const auto it=cache.find(dir);
      if(it!=cache.end()&&--it->second.engines<=0) cache.erase(it);
    }
  }

  bool is_unit_voice(const voice_info& info)
  {
    return path::isfile(path::join(info.get_data_path(),"units.bin"));
  }

  us_engine_impl::us_engine_impl(const voice_info& info_):
    hts_engine_impl("unit",info_)
  {
  }

  us_engine_impl::~us_engine_impl()
  {
    db.reset();
    if(holds) release_db(data_path);
  }

  hts_engine_impl::pointer us_engine_impl::do_create() const
  {
    return pointer(new us_engine_impl(info));
  }

  bool us_engine_impl::supports_quality(quality_t) const
  {
    return true;
  }

  sample_rate_t us_engine_impl::get_sample_rate_for_quality(quality_t) const
  {
    return sample_rate_24k;
  }

  void us_engine_impl::do_initialize()
  {
    if(!holds){ hold_db(data_path); holds=true; }
    db=open_db(data_path);
    struct hand_back { std::shared_ptr<const fasih_us::voice>& p; ~hand_back(){ p.reset(); } } back_{db};
    sample_rate=static_cast<sample_rate_t>(db->sample_rate());
    // 2.2: the voice's join network, when the user switched it on for this voice (Fasih menu, Voice networks):
    // loaded when the voice has learned it. 3.1.1: never learned here, only in that window; without it, units are
    // chosen with the plain spectral and pitch distance
    load_net_if_wanted();
#ifdef FASIH_US_VOCODER
    // neural smoothing: on for voices that ask for it (weights.txt "vocoder 1"), when the vocoder is installed
    if(db->get_weights().vocoder>0||db->has_mel())
      {
        std::string ort, dir=vocoder_dir(ort);
        if(!dir.empty()&&exists(dir+"/vocos_core.onnx")&&!ort.empty()&&exists(ort))
          { try { voc=fasih_us::vocoder::shared(ort,dir); } catch(...) { voc.reset(); } }
      }
#endif
    // 2.2: a spectrum voice with no recordings of its own cannot speak without the vocoder: it is refused here (the
    // driver says so) instead of speaking silence; one that also has its recordings speaks from them
    if(db->has_mel()&&!db->has_audio()&&!voc)
      throw std::runtime_error("fasih_us: this voice needs Fasih's vocoder, which is not installed");
  }

  void us_engine_impl::do_reset()
  {
  }

  void us_engine_impl::load_net_if_wanted()
  {
    // a network is learned only from the Voice networks window, never here while the voice speaks
    if(!db||!db->update_net_switch()) return;
    db->load_join_net();
  }

  bool us_engine_impl::vocoder_off() const
  {
#ifdef FASIH_US_VOCODER
    if(const char* e=std::getenv("FASIH_VOCODER")) return std::string(e)=="0";
    std::string ort, dir=vocoder_dir(ort);
    return dir.empty()||exists(dir+"/off");
#else
    return true;
#endif
  }

  namespace
  {
    // Fasih Android 1.2, Arthur Premium: the ch that ends the name of the letter h by itself, recorded 18 dB under its vowel,
    // is brought up, or the letter was heard as "age" or "eight". The phrase goes from c0 to c1, its first piece from a0 to a1.
    void lift_letter_h(const fasih_us::voice& v,const std::vector<fasih_us::target>& T,std::size_t c0,std::size_t c1,std::size_t a0,std::size_t a1,
                 const fasih_us::select_result& sel,std::vector<float>& out)
    {
      const int sr=v.sample_rate();
      std::size_t s=c0; while(s<c1&&T[s].phone<0) ++s;
      std::size_t e=s; while(e<c1&&T[e].phone>=0) ++e;
      if(s==e||s<a0||s>=a1) return;
      auto length=[&](std::size_t k)->double{
        if(k-a0>=sel.units.size()) return 0;
        const int64_t id=sel.units[k-a0];
        if(id<0) return sel.pause_ms[k-a0]*sr/1000.0;
        const auto& u=v.units()[id]; return double(u.end-u.start);
      };
      double tot=0; for(std::size_t k=a0;k<a1;++k) tot+=length(k);
      if(tot<=0) return;
      const double scale=double(out.size())/tot;
      double at=0; for(std::size_t k=a0;k<s;++k) at+=length(k);
      if(e-s==4&&e<=a1&&v.phone_name(T[s].phone)=="ey"&&v.phone_name(T[e-1].phone)=="ch")
        {
          at+=length(s)+length(s+1);
          const std::size_t from=std::size_t(at*scale), n=std::size_t(sr/100);
          // only above 1500 Hz, where a ch is (a second-order high pass), so the recording's room is not brought up with it
          const double w=2*3.14159265358979323846*1500.0/sr, c=std::cos(w), q=std::sin(w)/std::sqrt(2.0), a=1+q;
          const double b0=(1+c)/2/a, b1=-(1+c)/a, a1_=-2*c/a, a2_=(1-q)/a;
          double x1=0,x2=0,y1=0,y2=0;
          for(std::size_t j=from;j<out.size();++j)
            {
              const double x=out[j], y=b0*x+b1*x1+b0*x2-a1_*y1-a2_*y2;
              x2=x1; x1=x; y2=y1; y1=y;
              out[j]=float(x+3.0*std::min(1.0,double(j-from)/n)*y);
            }
        }
    }
  }

  void us_engine_impl::do_synthesize()
  {
    const double t_msg=fasih_us::prof_ms();
    // the voice as the switch wants it now, for this sentence only
    struct hand_back { std::shared_ptr<const fasih_us::voice>& p; ~hand_back(){ p.reset(); } } back_{db};
    db=open_db(data_path);
    load_net_if_wanted();       // 2.2: the switch can change while the voice is loaded
    const double t_net=fasih_us::prof_ms();
    const auto& utt=input->lbegin()->get_segment().get_relation().get_utterance();
    const std::string& ut=utt.get_utt_type();
    char type=(ut.find('q')!=std::string::npos&&ut!="whq")?'q':(ut=="e"?'e':'s');
    // 2.2: what ends the sentence, for the pitch of its last phrase: every question rises, whq included
    const char sentence_end=(ut.find('q')!=std::string::npos)?'q':'s';
    static const bool prosody_on=!(std::getenv("FASIH_PROSODY")&&std::string(std::getenv("FASIH_PROSODY"))=="0");
    std::vector<fasih_us::target> T;
    std::vector<int> first_target;  // per label
    std::size_t nlab=0;
    for(auto it=input->lbegin();it!=input->lend();++it) ++nlab;
    std::size_t i=0;
    double ms_name=0, ms_parse=0;
    for(auto it=input->lbegin();it!=input->lend();++it,++i)
      {
        first_target.push_back(T.size());
        fasih_us::target l,r;
        const double tn0=fasih_us::prof_ms();
        const std::string& lname=it->get_name();
        const double tn1=fasih_us::prof_ms();
        const bool parsed=db->parse_label(lname,type,l,r);
        ms_name+=tn1-tn0; ms_parse+=fasih_us::prof_ms()-tn1;
        if(parsed){T.push_back(l);T.push_back(r);}
        else
          {
            l.phone=-1;
            double ms=(i==0)?30:(i+1==nlab)?60:180;
            const auto& seg=it->get_segment();
            if(seg.has_feature("break_time"))
              {
                int b=seg.get("break_time").as<int>();
                if(b>0) ms=b;
              }
            l.pause_ms=ms;
            T.push_back(l);
          }
      }
    first_target.push_back(T.size());
    // 3.1: a letter's name or a very short word by itself (up to five sounds; fading out by seven): said at the pace it was
    // recorded at, not at the faster one that brings the voice's sentences to the pace of Fasih's other voices, which hurried it
    const double lone=fasih_us::mark_lone(*db,T);
    // Fasih Android 1.2: Arthur said letters and single words with pieces of hurried speech (the name of h took 90 ms and
    // was heard as "it's"): in a phrase of up to eight sounds the length a sound should have counts more in the choice
    const bool arthur=(info.get_name()=="Arthur Premium");
    if(arthur)
      for(std::size_t a=0;a<T.size();)
        {
          if(T[a].phone<0){ ++a; continue; }
          std::size_t b=a;
          while(b<T.size()&&T[b].phone>=0) ++b;
          const double part=std::max(0.0,std::min(1.0,(20.0-double(b-a))/4.0));
          for(std::size_t k=a;k<b;++k) T[k].dur_more=1.0+(2.0/0.6-1.0)*part;
          a=b;
        }
    // label of every target
    std::vector<int> lab_of(T.size());
    for(std::size_t l=0;l+1<first_target.size();++l)
      for(int k=first_target[l];k<first_target[l+1];++k) lab_of[k]=l;
    std::vector<label_sequence::iterator> labs;
    for(auto it=input->lbegin();it!=input->lend();++it) labs.push_back(it);
    // the voice's own rate factor (weights.txt "rate"), so premium voices speak at the same pace as the others
    const double own=db->get_weights().rate>0?db->get_weights().rate:1.0;
    const double speed=((rate>0)?rate:1.0)*(own>1.0?std::pow(own,1.0-lone):own);
    // 2.2: a voice with pitch marks changes pitch by PSOLA, period by period, so its timbre stays the speaker's;
    // the speed changer then only changes the speed (it resampled, moving the timbre with the pitch)
    const bool psola_pitch=prosody_on&&db->has_marks()&&!db->has_mel()&&!db->intonation_off();
    const double pitch_setting=std::exp(pitch_shift);
    const double pitch=psola_pitch?1.0:pitch_setting;
    const bool mod=std::fabs(speed-1.0)>1e-3||std::fabs(pitch-1.0)>1e-3;
    sonic_owner sonic;
    sonicStream& sn=sonic.s;
    if(mod)
      {
        sn=sonicCreateStream(db->sample_rate(),1);
        if(!sn) throw std::runtime_error("fasih_us: cannot change the speed");
        sonicSetSpeed(sn,float(speed)); sonicSetPitch(sn,float(pitch)); sonicSetQuality(sn,1);
      }
    std::vector<float> rd(4096);
    double out_pos=0;   // samples before speed change
    auto emit=[&](const float* x,std::size_t n)->bool{
      const std::size_t block=1024;
      for(std::size_t a=0;a<n;a+=block)
        {
          if(output->is_stopped()) return false;
          std::size_t m=std::min(block,n-a);
          std::vector<double> d(x+a,x+a+m);
          if(eq) for(auto& v: d) v=eq->apply(v);
          try { output->process(d.data(),m); }
          catch(...) { output->stop(); return false; }
        }
      return true;
    };
    auto pass=[&](const float* x,std::size_t n,bool flush)->bool{
      if(!sn) return emit(x,n);
      if(output->is_stopped()) return false;            // 2.2: a stop is noticed before the next stage, not only at output
      if(n&&!sonicWriteFloatToStream(sn,const_cast<float*>(x),int(n))) return false;
      if(flush&&!sonicFlushStream(sn)) return false;
      int got;
      while((got=sonicReadFloatFromStream(sn,rd.data(),int(rd.size())))>0)
        if(!emit(rd.data(),got)) return false;
      return true;
    };
    // phrase by phrase: a pause cuts the search anyway, so each phrase is spoken as soon as it is ready
    std::size_t c0=0;
    bool ok=true;
    double hiss_ms=0;
    if(std::FILE* po=fasih_us::prof_out()) std::fprintf(po,"premium: %zu half-phones, ready to choose %.0f ms into the message (network check %.0f ms, labels %.0f ms: making them %.0f ms, reading them %.0f ms)\n",T.size(),fasih_us::prof_ms()-t_msg,t_net-t_msg,fasih_us::prof_ms()-t_net,ms_name,ms_parse);
    // 2.22: the sound starts once what is ready covers the time the next piece will take to choose. The engine times its
    // own pieces (choosing, joining and smoothing, per half-phone looked at), so on a fast computer the first piece is
    // played at once, and on a slower one the first pieces wait for each other instead of the voice saying a syllable
    // or two, stopping while it chooses the next piece, and going on. FASIH_SLOW=n makes every piece take n times as
    // long (to try this on a fast computer).
    bool started=false;
    std::vector<float> waiting;          // sound kept until the start
    double spent_ms=0, looked=0;         // time spent on the pieces so far, and the half-phones they looked at
    // Fasih Android 1.2: a phone is not always as fast as the pieces timed so far (other apps, the screen reader, a hot
    // processor slowing down). When a later piece came late, the sound ran out in the middle of a word and the player
    // started again: heard as a crackle, at random, and never in a converted file. So the start also waits for a cushion
    // (FASIH_CUSHION_MS, 160 ms by default) and, when choosing is slower than speaking, for what the rest of the
    // sentence will lack.
    static const double CUSHION=std::getenv("FASIH_CUSHION_MS")?std::atof(std::getenv("FASIH_CUSHION_MS")):160.0;
    // FASIH_GUARD=0 switches the two guards off, FASIH_JITTER=n makes one piece in four take up to n times as long, at
    // random (to try them on a computer)
    static const bool GUARD=!(std::getenv("FASIH_GUARD")&&std::string(std::getenv("FASIH_GUARD"))=="0");
    static const bool NO_XFADE=std::getenv("FASIH_XFADE")&&std::string(std::getenv("FASIH_XFADE"))=="0";   // test: the old fade-out/fade-in at piece cuts
    static const double JITTER=std::getenv("FASIH_JITTER")?std::atof(std::getenv("FASIH_JITTER")):0;
    static std::minstd_rand jitter_rng(12345);
    double made_ms=0;                    // sound made so far in this sentence, and the half-phones it covers
    std::size_t made_from=std::size_t(-1);
    // the sound handed on so far and when the first of it was: what is still to be heard, for the guard below
    double passed_ms=0; std::chrono::steady_clock::time_point play0;
    double join_ms=0;                    // the longest joining of a piece so far
    // The stages after this one (volume, limiter, times) each keep a few milliseconds until more sound comes, and the last
    // one gathers blocks of 100 ms: what is passed is not all on its way to the listener
    static const double OUTPUT_KEEPS=25, OUTPUT_BLOCK=100; // ms
    // what is still to be heard now; when the sound ran out, the count starts again from here
    auto left_ms=[&]()->double{
      const auto now=std::chrono::steady_clock::now();
      const double left=passed_ms-std::chrono::duration<double,std::milli>(now-play0).count();
      if(left<0){ passed_ms=0; play0=now; return 0; }
      return left;
    };
    static const double SLOW=std::getenv("FASIH_SLOW")?std::atof(std::getenv("FASIH_SLOW")):0;
    std::vector<int> timed(labs.size(),0);
    while(ok&&c0<T.size())
      {
        std::size_t c1=c0+1;
        while(c1<T.size()&&T[c1].phone>=0) ++c1;
        while(c1<T.size()&&T[c1].phone<0&&c1+1<T.size()&&T[c1+1].phone<0) ++c1; // keep runs of pauses together
        // a long phrase is cut where an unvoiced stop's (silent) closure begins, so it starts playing at once:
        // a short first piece, then longer ones; each is chosen with a look-ahead and continues from the unit
        // spoken last, so the choice is practically that of the whole phrase
        std::vector<std::size_t> cuts{c0};
        {
          static const int FP=std::getenv("FASIH_FIRST")?std::atoi(std::getenv("FASIH_FIRST")):0;
          std::size_t last=c0, minlen=FP>0?std::size_t(FP):(voc?8:std::size_t(db->get_weights().first_piece));
          if(db->whole_sentence()) minlen=T.size()+1;   // the whole phrase in one piece
          for(std::size_t k=c0+1;k+8<c1;++k)
            {
              const auto& t=T[k];
              if(t.phone<0||t.half!=0||db->is_closure.empty()) continue;
              // later pieces start at the silent closure of an unvoiced stop; the first may also start at a
              // voiced stop, whose closure is a quiet voice bar, so the first sound comes sooner
              const bool first=cuts.size()==1;
              if(!db->is_closure[t.phone]&&!(first&&!db->is_stop.empty()&&db->is_stop[t.phone])) continue;
              if(T[k-1].phone==t.phone) continue;      // never inside a doubled consonant: its halves would come apart
              if(k-last<minlen) continue;
              // 2.2: the pieces after the first grow step by step (about twice the one before, up to 40 half-phones),
              // so each is chosen while the one before is still playing: with a single long second piece, a long
              // sentence waited for that whole piece before its second block of sound, and a slower computer heard
              // a stop at the start of the sentence
              cuts.push_back(k); minlen=std::min<std::size_t>(40,std::max<std::size_t>(12,2*(k-last))); last=k;
            }
        }
        cuts.push_back(c1);
        int64_t spoken=-1;
        // 2.2: the last few milliseconds of a streamed piece wait until the next piece is chosen: when it carries straight
        // on from it (the same recording), both are played as written; otherwise the held part is faded as before
        std::vector<float> held;
        std::vector<float> tail;           // Fasih Android 1.2: how the recording goes on after the held part
        // Fasih Android 1.2: while the next piece is being chosen, the held end waits to be joined to it. Only when the
        // sound is about to run out does it go out alone, followed by how its own recording goes on (the closure of a
        // stop) fading away: a short wait inside the closure instead of a stop in the middle of a sound (a crackle).
        // (the speed changer is flushed with it: it keeps the last few milliseconds back otherwise)
        // Before, it was let go whenever the wait might have been too long, which was heard as slight breaks
        const std::function<void()> meanwhile=[&]{
          if(!GUARD||!started||held.empty()||left_ms()>OUTPUT_BLOCK+60+1.5*join_ms) return;
          std::vector<float>& f=tail.empty()?held:tail;      // what fades
          const std::size_t m=f.size();
          for(std::size_t j=0;j<m;++j) f[j]*=float(0.5+0.5*std::cos(3.14159265358979323846*double(j+1)/m));
          std::vector<float> to(held);
          to.insert(to.end(),tail.begin(),tail.end());
          // silence pushes the faded end through the next stages, or it would be heard only later, after a cut
          to.insert(to.end(),std::size_t(db->sample_rate()*speed*OUTPUT_KEEPS/1000.0),0.0f);
          held.clear(); tail.clear();
          passed_ms+=double(to.size())*1000.0/double(db->sample_rate())/speed;
          if(!pass(to.data(),to.size(),true)) ok=false;
          else try { output->push(); } catch(...) { output->stop(); ok=false; }
        };
        const std::size_t HOLD=db->sample_rate()/100;
        std::vector<float> spoken_audio;   // context for the vocoder across streamed pieces
        std::vector<float> spoken_mel;     // the same for spectrum voices
        for(std::size_t ci=0;ok&&ci+1<cuts.size();++ci)
          {
            std::size_t a0=cuts[ci], a1=cuts[ci+1];
            // 2.2: the first piece looks 4 half-phones past its end (the others 10): it is cut at a silent closure, and
            // the piece after it carries on from it, so the shorter look only makes the first sound come sooner
            std::size_t la=std::min<std::size_t>(c1,a1+(ci+2<cuts.size()?(ci==0?4:10):0));
            std::vector<fasih_us::target> sub(T.begin()+a0,T.begin()+la);
            auto tp0=std::chrono::steady_clock::now();
            fasih_us::select_result sel=fasih_us::select_units(*db,sub,-1,spoken,meanwhile);
            if(SLOW>1||JITTER>1)
              {
                const double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-tp0).count()+join_ms;
                double nap=SLOW>1?ms*(SLOW-1):0;
                if(JITTER>1&&jitter_rng()%4==0) nap+=ms*(SLOW>1?SLOW:1)*(JITTER-1)*double(jitter_rng()%1000)/1000.0;
                const auto end=std::chrono::steady_clock::now()+std::chrono::duration<double,std::milli>(nap);
                while(std::chrono::steady_clock::now()<end){ meanwhile(); std::this_thread::sleep_for(std::chrono::milliseconds(2)); }
              }
            meanwhile();
            if(!ok) break;
            auto tp1=std::chrono::steady_clock::now();
            sel.units.resize(a1-a0); sel.pause_ms.resize(a1-a0);
            int64_t first_new=-1; for(auto id: sel.units) if(id>=0){ first_new=id; break; }
            const bool carries_on=ci>0&&!held.empty()&&fasih_us::contiguous(db->units(),spoken,first_new)&&sel.units.size()&&sel.units[0]>=0;
            // Fasih Android 1.2: a piece that starts right where the held end of the one before stops (no pause between
            // them) was chosen to join it, so it is joined like any other two units (concatenate, seam::prev). Before, the held end faded out to nothing and the new piece faded in from
            // nothing 2.5 ms later; where a stop's closure is not silent in the recordings (Khaled Premium), that
            // little gap was heard as a crackle at the cut (درجة الحرارةِ مرتفعة).
            const bool joins_held=ci>0&&!held.empty()&&sel.units.size()&&sel.units[0]>=0;
            const bool seam_join=joins_held&&!carries_on&&!NO_XFADE&&!tail.empty();
            std::vector<float> before;         // the held part and what follows it in its recording
            std::size_t back=0;
            if(seam_join){ before=held; before.insert(before.end(),tail.begin(),tail.end()); }
            tail.clear();
            const int64_t prev_spoken=spoken;
            for(auto id: sel.units) if(id>=0) spoken=id;
            const bool more=ci+2<cuts.size();
            std::vector<float> out; std::vector<size_t> jn, nat;
            double pitch_plan_ms=0;
            if(std::getenv("FASIH_JOINLOG")) fasih_us::natural_boundaries=&nat;
            // spectrum frames only with the vocoder; a voice that also has its recordings uses them otherwise (2.2)
            const bool use_mel=db->has_mel()&&(voc||!db->has_audio());
            if(use_mel)
              {
                // spectrum voice: the units' mel frames, made audible by the vocoder (always on for these voices)
                std::vector<float> frames;
                fasih_us::concatenate_mel(*db,sel,frames,jn);
#ifdef FASIH_US_VOCODER
                if(voc){ try { voc->process_mel(frames,jn,spoken_mel,out); } catch(...) { out.assign(frames.size()/100*256,0.0f); } }
                else
#endif
                out.assign(frames.size()/100*256,0.0f);   // no vocoder installed: silence rather than noise
                spoken_mel.insert(spoken_mel.end(),frames.begin(),frames.end());
                if(spoken_mel.size()>2400) spoken_mel.erase(spoken_mel.begin(),spoken_mel.end()-2400);
              }
            else
              {
                fasih_us::seam sm; sm.open_start=carries_on||(joins_held&&!NO_XFADE); sm.open_end=more;
                if(seam_join)
                  {
                    sm.prev=&before; sm.prev_end=held.size(); sm.back=&back;
                    if(prev_spoken>=0&&db->units()[prev_spoken].lf0r>0) sm.prev_f0=std::exp(db->units()[prev_spoken].lf0r);
                  }
                if(more) sm.tail=&tail;
                sm.carry=&hiss_ms;
                for(std::size_t k=a0+1;k<a1;++k)
                  if(T[k].phone>=0&&(k+1>=T.size()||T[k+1].phone<0)&&labs[lab_of[k]]->is_pausal_ta_marbuta())
                    sm.ta_marbuta.push_back(k-a0);
                  else if(T[k].phone>=0&&(k+1>=T.size()||T[k+1].phone<0)&&labs[lab_of[k]]->is_pausal_long_ta_marbuta())
                    sm.long_ta_marbuta.push_back(k-a0);
                if(psola_pitch)
                  {
                    // the end of this piece: the phrase goes on (0), a pause inside the sentence ('c'), or its end
                    bool last_phrase=true;
                    for(std::size_t z=c1;z<T.size();++z) if(T[z].phone>=0){ last_phrase=false; break; }
                    const char end=more?0:(last_phrase?sentence_end:'c');
                    fasih_us::prosody pr;
                    fasih_us::plan_pitch(*db,sel,ci>0?prev_spoken:-1,end,pitch_setting,pr);
                    fasih_us::concatenate(*db,sel,out,1.0,&jn,sm,&pr);
                  }
                else fasih_us::concatenate(*db,sel,out,1.0,&jn,sm);
              }
            if(arthur&&!use_mel&&ci==0) lift_letter_h(*db,T,c0,c1,a0,a1,sel,out);
            if(std::getenv("FASIH_PROFILE")){ auto tp2=std::chrono::steady_clock::now(); std::fprintf(stderr,"piece %zu units: select %.1f ms, join %.1f ms\n",a1-a0,std::chrono::duration<double,std::milli>(tp1-tp0).count(),std::chrono::duration<double,std::milli>(tp2-tp1).count()); }
#ifdef FASIH_US_VOCODER
            // neural smoothing (can be switched off without restarting: a file named "off" in the vocoder folder)
            if(!use_mel&&voc&&!vocoder_off())
              {
                std::vector<float> y;
                try { voc->process(out,jn,spoken_audio,y,db->get_weights().vocoder>=2||(std::getenv("FASIH_VOCODER_JOINS")&&std::string(std::getenv("FASIH_VOCODER_JOINS"))=="1")); out.swap(y); } catch(...) {}
              }
#endif
            spoken_audio.insert(spoken_audio.end(),out.begin(),out.end());
            if(spoken_audio.size()>8192) spoken_audio.erase(spoken_audio.begin(),spoken_audio.end()-8192);
            double tot=0; std::vector<double> len(sel.units.size());
            for(std::size_t k=0;k<sel.units.size();++k)
              {
                if(sel.units[k]>=0){ const auto& u=db->units()[sel.units[k]]; len[k]=double(u.end-u.start);}
                else len[k]=sel.pause_ms[k]*db->sample_rate()/1000.0;
                tot+=len[k];
              }
            double scale=(tot>0)?out.size()/tot:1.0;
            double pos=out_pos;
            for(std::size_t k=0;k<sel.units.size();++k)
              {
                int l=lab_of[a0+k];
                if(!timed[l]){ labs[l]->set_time(int(pos/speed)); labs[l]->set_duration(0); timed[l]=1;}
                labs[l]->set_duration(labs[l]->get_duration()+int(len[k]*scale/speed));
                pos+=len[k]*scale;
              }
            out_pos+=out.size();
            {
              // 2.2: FASIH_JOINLOG=file appends where every join lands in the emitted audio (sample index), to measure
              // what can be heard at joins (tools/join_jumps.py)
              static std::FILE* jl=std::getenv("FASIH_JOINLOG")?std::fopen(std::getenv("FASIH_JOINLOG"),"a"):nullptr;
              static uint64_t emitted=0;
              if(jl)
                {
                  // the mismatch each join was chosen with: pitch (semitones) and energy (log units) between the two sides
                  const auto& U=db->units();
                  for(std::size_t k=0;k+1<sel.units.size();++k)
                    {
                      int64_t a=sel.units[k], b=sel.units[k+1];
                      if(a<0||b<0||fasih_us::contiguous(U,a,b)) continue;
                      double st=(U[a].lf0r>0&&U[b].lf0l>0)?12.0/std::log(2.0)*(U[b].lf0l-U[a].lf0r):999;
                      double en=fasih_us::half_to_float(U[b].jl[0])-fasih_us::half_to_float(db->end_features(U[a])[0]);
                      std::fprintf(jl,"m %.3f %.3f %d %d\n",st,en,int(U[a].phone),int(U[b].phone));
                    }
                }
              if(jl){ for(auto x: jn) std::fprintf(jl,"%llu\n",(unsigned long long)(emitted+x)); for(auto x: nat) std::fprintf(jl,"n%llu\n",(unsigned long long)(emitted+x)); std::fflush(jl); }
              fasih_us::natural_boundaries=nullptr;
              emitted+=out.size();
            }
            if(!use_mel)
              {
                if(!held.empty()&&back>0) held.resize(held.size()-std::min(back,held.size()));     // said again by the join
                else if(!held.empty()&&!carries_on&&joins_held&&!NO_XFADE)
                  {
                    // a join between two pieces: the held end cross-fades into the new piece's start
                    const std::size_t m=std::min(held.size(),out.size());
                    for(std::size_t j=0;j<m;++j)
                      {
                        const double g=0.5+0.5*std::cos(3.14159265358979323846*double(j+1)/double(m+1));
                        out[j]=float(held[held.size()-m+j]*g+out[j]*(1.0-g));
                      }
                    held.resize(held.size()-m);
                  }
                else if(!held.empty()&&!carries_on)
                  {
                    // the next piece does not carry on: the held end gets the fade the piece would have had
                    const std::size_t m=held.size();
                    for(std::size_t j=0;j<m;++j) held[j]*=float(0.5+0.5*std::cos(3.14159265358979323846*double(j+1)/m));
                  }
                std::vector<float> both; both.swap(held);
                both.insert(both.end(),out.begin(),out.end());
                out.swap(both);
                if(more&&out.size()>HOLD){ held.assign(out.end()-HOLD,out.end()); out.resize(out.size()-HOLD); }
              }
            {
              const double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-tp0).count();
              join_ms=std::max(join_ms,std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-tp1).count());
              spent_ms+=ms; looked+=double(la-a0);
            }
            if(!started)
              {
                waiting.insert(waiting.end(),out.begin(),out.end());
                const bool last=a1>=T.size();
                // the half-phones the next piece will look at: the rest of this phrase's cuts, or a first piece of the next
                std::size_t next=12;
                if(more){ std::size_t b1=cuts[ci+2]; next=std::min<std::size_t>(c1,b1+(ci+3<cuts.size()?10:0))-a1; }
                const double next_ms=looked>0?spent_ms/looked*double(next):0;
                // the silence before the first sound is not played (the driver cuts it), so it does not count
                std::size_t quiet=0;
                while(quiet<waiting.size()&&std::fabs(waiting[quiet])<0.002f) ++quiet;
                const double ready_ms=double(waiting.size()-quiet)*1000.0/double(db->sample_rate())/speed;
                // a margin for pieces that take longer per half-phone than the ones timed so far (measured: up to about
                // twice as long after the short first piece alone, less once more has been timed)
                const double margin=ci==0?2.0:1.5;
                if(made_from==std::size_t(-1)) made_from=a0;
                made_ms=double(waiting.size())*1000.0/double(db->sample_rate())/speed;
                double lack=0;
                if(GUARD&&!last&&looked>0&&a1>made_from)
                  {
                    const double rest=double(T.size()-a1);
                    const double choose_rest=spent_ms/looked*rest*1.15;   // the look-ahead is looked at twice
                    const double speak_rest=made_ms/double(a1-made_from)*rest;
                    lack=std::max(0.0,choose_rest-speak_rest);
                  }
                if(last||ready_ms>=std::max(margin*next_ms,1.5*lack)+30+CUSHION) started=true;
                if(output->is_stopped()) ok=false;
                else if(started)
                  {
                    if(std::FILE* po=fasih_us::prof_out()) std::fprintf(po,"engine passes its first sound %.0f ms into the message, with %.0f ms of sound ready (next piece about %.0f ms)\n",fasih_us::prof_ms()-t_msg,ready_ms,next_ms);
                    play0=std::chrono::steady_clock::now();
                    passed_ms=double(waiting.size())*1000.0/double(db->sample_rate())/speed;
                    ok=pass(waiting.data(),waiting.size(),last);
                    std::vector<float>().swap(waiting);
                  }
              }
            else
              {
                left_ms();
                passed_ms+=double(out.size())*1000.0/double(db->sample_rate())/speed;
                ok=pass(out.data(),out.size(),a1>=T.size());
              }
          }
        c0=c1;
      }
  }
}
