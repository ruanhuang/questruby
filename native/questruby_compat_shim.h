/* QuestRuby Phase 2 compat shim, slices A-D + Color/Tone/Rect/Table/Bitmap/Font/Viewport data classes: Ruby 1.8/1.9-isms that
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
 * Color/Tone/Rect/Table: smallest RGSS data-class skeletons
 * (initialize/set; Color red/green/blue/alpha clamped to 0..255;
 * Tone red/green/blue clamped to -255..255, gray to 0..255; Rect
 * integer x/y/width/height, empty? when width or height <= 0;
 * Table 1-3 dimensions, []/[]=, resize preserving overlap;
 * equality; Bitmap CPU pixel buffer, get/set_pixel, dispose;
 * Font name/size/bold/italic/color with class defaults, no
 * rendering or font-file loading claimed; Viewport rect/visible/
 * z/ox/oy/color/tone state, no rendering claimed).
 * Marshal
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
    "end\n"
    "class Table\n"
    "  attr_reader :xsize, :ysize, :zsize\n"
    "  def initialize(xsize, ysize = 1, zsize = 1)\n"
    "    @xsize = [xsize.to_i, 0].max\n"
    "    @ysize = [ysize.to_i, 0].max\n"
    "    @zsize = [zsize.to_i, 0].max\n"
    "    @data = Array.new(@xsize * @ysize * @zsize, 0)\n"
    "  end\n"
    "  def resize(xsize, ysize = 1, zsize = 1)\n"
    "    old = [@xsize, @ysize, @zsize, @data]\n"
    "    initialize(xsize, ysize, zsize)\n"
    "    [@zsize, old[2]].min.times do |z|\n"
    "      [@ysize, old[1]].min.times do |y|\n"
    "        [@xsize, old[0]].min.times do |x|\n"
    "          @data[x + @xsize * (y + @ysize * z)] =\n"
    "            old[3][x + old[0] * (y + old[1] * z)]\n"
    "        end\n"
    "      end\n"
    "    end\n"
    "    self\n"
    "  end\n"
    "  def [](x, y = 0, z = 0)\n"
    "    return nil unless x >= 0 && x < @xsize && y >= 0 &&\n"
    "      y < @ysize && z >= 0 && z < @zsize\n"
    "    @data[x + @xsize * (y + @ysize * z)]\n"
    "  end\n"
    "  def []=(x, *args)\n"
    "    value = args.pop; y = args[0] || 0; z = args[1] || 0\n"
    "    return value unless x >= 0 && x < @xsize && y >= 0 &&\n"
    "      y < @ysize && z >= 0 && z < @zsize\n"
    "    @data[x + @xsize * (y + @ysize * z)] = value.to_i\n"
    "  end\n"
    "end\n"
    "class Bitmap\n"
    "  attr_reader :width, :height\n"
    "  def initialize(width, height)\n"
    "    @width = [width.to_i, 1].max; @height = [height.to_i, 1].max\n"
    "    @pixels = Array.new(@width * @height) { Color.new(0, 0, 0, 0) }\n"
    "    @disposed = false\n"
    "  end\n"
    "  def rect; Rect.new(0, 0, @width, @height); end\n"
    "  def disposed?; @disposed; end\n"
    "  def dispose; @disposed = true; @pixels = []; nil; end\n"
    "  def clear\n"
    "    @pixels = Array.new(@width * @height) { Color.new(0, 0, 0, 0) }\n"
    "    self\n"
    "  end\n"
    "  def get_pixel(x, y)\n"
    "    return Color.new(0, 0, 0, 0) if @disposed || x < 0 || y < 0 ||\n"
    "      x >= @width || y >= @height\n"
    "    c = @pixels[x + @width * y]\n"
    "    Color.new(c.red, c.green, c.blue, c.alpha)\n"
    "  end\n"
    "  def set_pixel(x, y, color)\n"
    "    return if @disposed || x < 0 || y < 0 || x >= @width || y >= @height\n"
    "    @pixels[x + @width * y] =\n"
    "      Color.new(color.red, color.green, color.blue, color.alpha)\n"
    "  end\n"
    "end\n"
    "class Font\n"
    "  attr_accessor :name, :bold, :italic, :color\n"
    "  attr_reader :size\n"
    "  @default_name = nil; @default_size = 24\n"
    "  @default_bold = false; @default_italic = false\n"
    "  @default_color = nil\n"
    "  class << self\n"
    "    attr_accessor :default_name, :default_size, :default_bold,\n"
    "      :default_italic, :default_color\n"
    "  end\n"
    "  def initialize(name = nil, size = nil)\n"
    "    @name = name.nil? ? Font.default_name : name\n"
    "    self.size = size.nil? ? Font.default_size : size\n"
    "    @bold = Font.default_bold; @italic = Font.default_italic\n"
    "    c = Font.default_color\n"
    "    @color = c ? Color.new(c.red, c.green, c.blue, c.alpha) :\n"
    "      Color.new(255, 255, 255, 255)\n"
    "  end\n"
    "  def size=(v); @size = [[v.to_i, 1].max, 1000].min; end\n"
    "end\n"
    "class Viewport\n"
    "  attr_accessor :visible, :z, :ox, :oy, :color, :tone\n"
    "  attr_reader :rect\n"
    "  def initialize(x = 0, y = 0, width = 0, height = 0)\n"
    "    @rect = x.is_a?(Rect) ? Rect.new(x.x, x.y, x.width, x.height) :\n"
    "      Rect.new(x, y, width, height)\n"
    "    @visible = true; @z = 0; @ox = 0; @oy = 0\n"
    "    @color = Color.new(0, 0, 0, 0); @tone = Tone.new(0, 0, 0, 0)\n"
    "    @disposed = false\n"
    "  end\n"
    "  def rect=(r); @rect = Rect.new(r.x, r.y, r.width, r.height); end\n"
    "  def disposed?; @disposed; end\n"
    "  def dispose; @disposed = true; nil; end\n"
    "  def flash(color, duration); nil; end\n"
    "  def update; nil; end\n"
    "end\n";





#endif
