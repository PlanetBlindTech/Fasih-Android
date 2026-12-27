//! The text rules of Phonon's own library (github.com/gradium-ai/xn-ptts, ptts/src/preprocess, MIT or Apache 2.0),
//! unchanged, behind two C functions. No text can stop the app: whatever goes wrong inside gives back null.
use std::ffi::{CStr, CString, c_char};
pub mod preprocess;

#[derive(Debug)]
pub enum Error { InvalidArgument(String) }
pub type Result<T> = std::result::Result<T, Error>;
impl Error { pub fn invalid_argument(s: impl Into<String>) -> Self { Self::InvalidArgument(s.into()) } }

/// The text as words, or null; `lang` is one of en fr de es pt ar hi ko pl sv fi no it nl ja. Freed by text_rules_free.
/// # Safety
/// Both are C strings.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn text_rules_apply(text: *const c_char, lang: *const c_char) -> *mut c_char {
    if text.is_null() || lang.is_null() { return std::ptr::null_mut(); }
    let (text, lang) = unsafe { (CStr::from_ptr(text), CStr::from_ptr(lang)) };
    std::panic::catch_unwind(|| {
        let lang: preprocess::Lang = lang.to_str().ok()?.parse().ok()?;
        let out = preprocess::normalize_text(&text.to_string_lossy(), lang, preprocess::Rules::DEFAULT);
        CString::new(out.replace('\0', " ")).ok()
    }).ok().flatten().map_or(std::ptr::null_mut(), CString::into_raw)
}

/// # Safety
/// `text` came from text_rules_apply, and is given back once.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn text_rules_free(text: *mut c_char) {
    if !text.is_null() { drop(unsafe { CString::from_raw(text) }); }
}
