use sesame_core::types::TaggedItem;

macro_rules! on_item {
    ($item:expr, $bound:ident => $body:expr) => {
        match $item {
            TaggedItem::Login($bound) => $body,
            TaggedItem::Identity($bound) => $body,
            TaggedItem::SecureNote($bound) => $body,
            TaggedItem::Card($bound) => $body,
            TaggedItem::WifiNetwork($bound) => $body,
            TaggedItem::SshKey($bound) => $body,
            TaggedItem::SoftwareLicense($bound) => $body,
            TaggedItem::Document($bound) => $body,
            TaggedItem::CustomRecord($bound) => $body,
        }
    };
}

pub(crate) fn revision(item: &TaggedItem) -> u32 {
    on_item!(item, inner => inner.revision)
}

pub(crate) fn created_at(item: &TaggedItem) -> u64 {
    on_item!(item, inner => inner.created_at)
}

pub(crate) fn set_lineage(item: &mut TaggedItem, created_at: u64, revision: u32) {
    on_item!(item, inner => {
        inner.created_at = created_at;
        inner.revision = revision;
    })
}
