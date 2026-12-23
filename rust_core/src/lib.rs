use ab_glyph::{FontRef, PxScale};
use image::{imageops::FilterType, GenericImageView, Rgba, RgbaImage};
use imageproc::drawing::draw_text_mut;
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::jint;
use jni::JNIEnv;
use rayon::prelude::*;
use std::fs;
use std::path::Path;
use webp::Encoder;

static FONT_BYTES: &[u8] = include_bytes!("../assets/meme_font.ttf");

fn draw_meme_text(canvas: &mut RgbaImage, text: &str, is_top: bool) {
    if text.trim().is_empty() { return; }
    let font = match FontRef::try_from_slice(FONT_BYTES) {
        Ok(f) => f,
        Err(_) => return,
    };
    let upper = text.to_uppercase();
    let font_size = if upper.len() > 18 { 42.0 } else if upper.len() > 10 { 54.0 } else { 66.0 };
    let scale = PxScale::from(font_size);
    let approx_w = (upper.len() as f32 * font_size * 0.52) as i32;
    let x = ((512 - approx_w) / 2).max(16);
    let y = if is_top { 14 } else { 512 - (font_size as i32) - 18 };

    let black = Rgba([0u8, 0u8, 0u8, 255u8]);
    for dx in -4..=4 {
        for dy in -4..=4 {
            if dx != 0 || dy != 0 {
                draw_text_mut(canvas, black, x + dx, y + dy, scale, &font, &upper);
            }
        }
    }
    draw_text_mut(canvas, Rgba([255u8, 255u8, 255u8, 255u8]), x, y, scale, &font, &upper);
}

fn process_one(input_path: &str, output_path: &str, top_text: &str, bottom_text: &str) -> Result<(), String> {
    let bytes = fs::read(input_path).map_err(|e| e.to_string())?;
    let img = image::load_from_memory(&bytes).map_err(|e| e.to_string())?;
    let (w, h) = img.dimensions();
    let scale = 512.0 / (w.max(h) as f32);
    let new_w = ((w as f32) * scale).round() as u32;
    let new_h = ((h as f32) * scale).round() as u32;

    let resized = img.resize_exact(new_w, new_h, FilterType::Lanczos3).to_rgba8();
    let mut canvas = RgbaImage::new(512, 512);
    image::imageops::overlay(&mut canvas, &resized, ((512 - new_w) / 2).into(), ((512 - new_h) / 2).into());

    draw_meme_text(&mut canvas, top_text, true);
    draw_meme_text(&mut canvas, bottom_text, false);

    let encoder = Encoder::from_rgba(&canvas, 512, 512);
    fs::write(output_path, &*encoder.encode(80.0)).map_err(|e| e.to_string())?;
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_leroux_wabatcher_RustBridge_processBatch<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    input_paths: JObjectArray<'local>,
    output_dir: JString<'local>,
    top_text: JString<'local>,
    bottom_text: JString<'local>,
) -> jint {
    let out_dir: String = env.get_string(&output_dir).map(Into::into).unwrap_or_default();
    let top: String = env.get_string(&top_text).map(Into::into).unwrap_or_default();
    let bottom: String = env.get_string(&bottom_text).map(Into::into).unwrap_or_default();
    let _ = fs::create_dir_all(&out_dir);

    let len = env.get_array_length(&input_paths).unwrap_or(0);
    let mut files = Vec::with_capacity(len as usize);
    for i in 0..len {
        if let Ok(obj) = env.get_object_array_element(&input_paths, i) {
            if let Ok(p) = env.get_string(&JString::from(obj)) {
                files.push(String::from(p));
            }
        }
    }

    let ok_count: usize = files.par_iter().enumerate().filter_map(|(idx, in_path)| {
        let out_file = Path::new(&out_dir).join(format!("sticker_{:02}.webp", idx + 1));
        process_one(in_path, out_file.to_str()?, &top, &bottom).ok().map(|_| 1)
    }).sum();

    ok_count as jint
}
