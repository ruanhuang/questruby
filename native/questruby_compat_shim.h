/* QuestRuby Phase 2 compat shim, slice A: Ruby 1.8/1.9-isms that
 * RGSS-era scripts rely on but modern CRuby removed. Written from
 * scratch for this project (Apache-2.0); evaluated once right after
 * ruby_options succeeds, in both the JNI module and the host smoke
 * so CI proves the same source on host and Android emulator.
 *
 * Slice A covers only: Fixnum/Bignum constant aliases (removed in
 * CRuby 3.2) and File.exists?/Dir.exists? (removed in CRuby 3.2).
 * $KCODE, encoding defaults, and require load-path behavior are
 * later slices (docs/ARCHITECTURE.md Phase 2 shim list). */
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
    "end\n";

#endif
