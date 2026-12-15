#![cfg(target_os = "android")]

mod state;

use gpui::{div, prelude::*, rgb, App, Application, Context, Window, WindowOptions};
use gpui_kit::component::{button::*, Root, Theme, ThemeMode};
use gpui_mobile::android::jni;
use state::{DemoCamera, LabState};

#[derive(Default)]
struct Lab {
    state: LabState,
}

impl Render for Lab {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        div()
            .size_full()
            .flex()
            .flex_col()
            .gap_4()
            .p_4()
            .bg(rgb(0x101419))
            .text_color(rgb(0xe9edf2))
            .child(div().text_xl().child("My iCSee — GPUI Lab"))
            .child("Только тестовые данные · без сети")
            .child(
                div()
                    .flex_1()
                    .flex()
                    .items_center()
                    .justify_center()
                    .rounded_lg()
                    .bg(rgb(0x222932))
                    .child(format!("Предпросмотр: {}", self.state.selected().label())),
            )
            .child(
                Button::new("entrance")
                    .primary()
                    .label("Вход")
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.state.select(DemoCamera::Entrance);
                        cx.notify();
                    })),
            )
            .child(
                Button::new("yard")
                    .label("Двор")
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.state.select(DemoCamera::Yard);
                        cx.notify();
                    })),
            )
    }
}

#[no_mangle]
fn android_main(app: android_activity::AndroidApp) {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("MyICSeeGpuiLab"),
    );
    jni::install_panic_hook();
    jni::init_platform(&app);
    let Some(platform) = jni::shared_platform() else {
        log::error!("Mobile platform unavailable");
        return;
    };
    Application::with_platform(platform.into_rc()).run(|cx: &mut App| {
        gpui_kit::init(cx);
        Theme::change(ThemeMode::Dark, None, cx);
        if let Err(error) = cx.open_window(WindowOptions::default(), |window, cx| {
            let view = cx.new(|_| Lab::default());
            cx.new(|cx| Root::new(view, window, cx))
        }) {
            log::error!("Lab window unavailable: {error:#}");
            return;
        }
        cx.activate(true);
    });
}
