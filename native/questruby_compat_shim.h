/* QuestRuby Phase 2 compat shim, slices A+B: Ruby 1.8/1.9-isms that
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
 * Mapping later $KCODE assignments onto encoding behavior, and
 * require load-path behavior, are later slices
 * (docs/ARCHITECTURE.md Phase 2 shim list). */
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
    "Encoding.default_external = Encoding::UTF_8\n";

#endif
