const EXTENSIONS = {
  image: 'jpg jpeg jpe png gif webp heic heif avif bmp tif tiff svg dng raw cr2 cr3 nef arw orf rw2 raf',
  video: 'mp4 m4v mov mkv webm 3gp 3g2 avi mpg mpeg ts mts m2ts wmv flv',
  audio: 'mp3 m4a aac wav flac ogg oga opus amr wma aiff mid midi',
  document: 'pdf doc docx odt rtf txt md csv tsv xls xlsx ods ppt pptx odp epub html htm xml json log pages numbers key',
};

const KIND_BY_EXTENSION = new Map(
  Object.entries(EXTENSIONS).flatMap(([kind, list]) => list.split(' ').map((ext) => [ext, kind])),
);

export function extensionOf(name) {
  return name.match(/\.([a-z0-9]{1,8})$/i)?.[1].toLowerCase() ?? '';
}

/** image, video, audio, document or other. Trusts the MIME type first, then the file name. */
export function kindOf(mime, name) {
  const top = mime.split('/')[0];
  if (top === 'image' || top === 'video' || top === 'audio') return top;
  const byName = KIND_BY_EXTENSION.get(extensionOf(name));
  if (byName) return byName;
  if (top === 'text' || /pdf|msword|officedocument|opendocument|ms-excel|ms-powerpoint|epub|rtf/.test(mime)) return 'document';
  return 'other';
}
