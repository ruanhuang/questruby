/* QuestRuby Phase 2 compat shim, slices A-D + Color/Tone/Rect data classes: Ruby 1.8/1.9-isms that
 * RGSS-era scripts rely on but modern CRuby removed. Written from
 * scratch for this project (Apache-2.0); evaluated once right after
 * ruby_options succeeds, in both the JNI module and the host smoke
 * so CI proves the same source on host and Android emulator.
 *
 * Slice A: Fixnum/Bignum constant aliases (removed in CRuby 3.2)
 * and File.exists?/Dir.exists? (removed in CRuby 3.2).
 * Slice B: $KCODE defaults to 'u' (UTF-8, the value RGSS-era
 * scripts most often set; modern CRuby has no $KCODE, so scripts
 * reading it got nil) and Encoding.default_external is UTF-8
 * (Android filenames are UTF-8; locale-derived defaults vary).
 * Slice C: '.' back on $LOAD_PATH. Ruby 1.9.2 removed the current
 * directory from the load path; RGSS-era scripts require files
 * relative to the game directory, so restoring '.' (the host is
 * expected to run the interpreter with the game dir as cwd, or
 * chdir there before loading scripts) restores 1.8 require
 * semantics. Host chdir-to-game-dir wiring is a later slice.
 * Slice D: later $KCODE assignments map onto
 * Encoding.default_external ('u' UTF-8, 's' Shift_JIS, 'e' EUC-JP,
 * 'n' ASCII-8BIT; other values leave it unchanged), via trace_var
 * since modern CRuby treats $KCODE as a plain global.
 * Color/Tone/Rect: smallest RGSS data-class skeletons
 * (initialize/set; Color red/green/blue/alpha clamped to 0..255;
 * Tone red/green/blue clamped to -255..255, gray to 0..255; Rect
 * integer x/y/width/height, empty? when width or height <= 0;
 * equality). Marshal
 * _dump/_load format is NOT claimed yet: verify the documented
 * format before adding it; default object Marshal only round-trips
 * within this runtime. */
#ifndef QUESTRUBY_COMPAT_SHIM_H
#define QUESTRUBY_COMPAT_SHIM_H

static const char questruby_compat_shim[] =
    "Fixnum = Integer unless defined?(Fixnum)\n"
    "Bignum = Integer unless defined?(Bignum)\n"
    "class << File\n"
    "  alias_method :exists?, :exist? unless respond_to?(:exists?)\n"
    "end\n"
    "class << Dir\n"
    "  alias_method :exists?, :exist? unless respond_to?(:exists?)\n"
    "end\n"
    "$KCODE = 'u' unless defined?($KCODE) && $KCODE\n"
    "Encoding.default_external = Encoding::UTF_8\n"
    "$LOAD_PATH << '.' unless $LOAD_PATH.include?('.')\n"
    "trace_var(:$KCODE) do |v|\n"
    "  case v.to_s[0]&.downcase\n"
    "  when 'u' then Encoding.default_external = Encoding::UTF_8\n"
    "  when 's' then Encoding.default_external = Encoding::Shift_JIS\n"
    "  when 'e' then Encoding.default_external = Encoding::EUC_JP\n"
    "  when 'n' then Encoding.default_external = Encoding::ASCII_8BIT\n"
    "  end\n"
    "end\n"
    "class Color\n"
    "  attr_reader :red, :green, :blue, :alpha\n"
    "  def initialize(red, green, blue, alpha = 255)\n"
    "    set(red, green, blue, alpha)\n"
    "  end\n"
    "  def set(red, green, blue, alpha = 255)\n"
    "    self.red = red; self.green = green\n"
    "    self.blue = blue; self.alpha = alpha\n"
    "    self\n"
    "  end\n"
    "  def red=(v); @red = [[v.to_f, 0.0].max, 255.0].min; end\n"
    "  def green=(v); @green = [[v.to_f, 0.0].max, 255.0].min; end\n"
    "  def blue=(v); @blue = [[v.to_f, 0.0].max, 255.0].min; end\n"
    "  def alpha=(v); @alpha = [[v.to_f, 0.0].max, 255.0].min; end\n"
    "  def ==(other)\n"
    "    other.is_a?(Color) && red == other.red &&\n"
    "      green == other.green && blue == other.blue &&\n"
    "      alpha == other.alpha\n"
    "  end\n"
    "end\n"
    "class Tone\n"
    "  attr_reader :red, :green, :blue, :gray\n"
    "  def initialize(red, green, blue, gray = 0)\n"
    "    set(red, green, blue, gray)\n"
    "  end\n"
    "  def set(red, green, blue, gray = 0)\n"
    "    self.red = red; self.green = green\n"
    "    self.blue = blue; self.gray = gray\n"
    "    self\n"
    "  end\n"
    "  def red=(v); @red = [[v.to_f, -255.0].max, 255.0].min; end\n"
    "  def green=(v); @green = [[v.to_f, -255.0].max, 255.0].min; end\n"
    "  def blue=(v); @blue = [[v.to_f, -255.0].max, 255.0].min; end\n"
    "  def gray=(v); @gray = [[v.to_f, 0.0].max, 255.0].min; end\n"
    "  def ==(other)\n"
    "    other.is_a?(Tone) && red == other.red &&\n"
    "      green == other.green && blue == other.blue &&\n"
    "      gray == other.gray\n"
    "  end\n"
    "end\n"
    "class Rect\n"
    "  attr_reader :x, :y, :width, :height\n"
    "  def initialize(x = 0, y = 0, width = 0, height = 0)\n"
    "    set(x, y, width, height)\n"
    "  end\n"
    "  def set(x, y, width, height)\n"
    "    self.x = x; self.y = y\n"
    "    self.width = width; self.height = height\n"
    "    self\n"
    "  end\n"
    "  def x=(v); @x = v.to_i; end\n"
    "  def y=(v); @y = v.to_i; end\n"
    "  def width=(v); @width = v.to_i; end\n"
    "  def height=(v); @height = v.to_i; end\n"
    "  def empty?; width <= 0 || height <= 0; end\n"
    "  def ==(other)\n"
    "    other.is_a?(Rect) && x == other.x && y == other.y &&\n"
    "      width == other.width && height == other.height\n"
    "  end\n"
    "end\n";


#endif
