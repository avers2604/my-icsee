#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum DemoCamera {
    #[default]
    Entrance,
    Yard,
}

impl DemoCamera {
    pub fn label(self) -> &'static str {
        match self {
            Self::Entrance => "Вход",
            Self::Yard => "Двор",
        }
    }
}

#[derive(Default)]
pub struct LabState {
    selected: DemoCamera,
}

impl LabState {
    pub fn selected(&self) -> DemoCamera {
        self.selected
    }

    pub fn select(&mut self, camera: DemoCamera) {
        self.selected = camera;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_synthetic_choices() {
        let mut state = LabState::default();
        assert_eq!(state.selected(), DemoCamera::Entrance);
        state.select(DemoCamera::Yard);
        assert_eq!(state.selected().label(), "Двор");
        state.select(DemoCamera::Yard);
        assert_eq!(state.selected(), DemoCamera::Yard);
        state.select(DemoCamera::Entrance);
        assert_eq!(state.selected().label(), "Вход");
    }
}
