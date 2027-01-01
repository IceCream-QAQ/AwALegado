# The supplied NativeAOT ELF has already been stripped and verified.
%global debug_package %{nil}
%global __os_install_post %{nil}
%global _build_id_links none

Name:           awalegado
Version:        %{app_version}
Release:        %{app_release}.el%{el_major}
Summary:        Yuntu book reader with local and Legado Web libraries
License:        NOASSERTION
URL:            https://github.com/IceCream-QAQ/AwALegado
Requires:       glibc >= %{glibc_floor}
Requires:       libicu, openssl-libs, ca-certificates, fontconfig, libX11, sqlite-libs
Recommends:     gstreamer1-plugins-base, gstreamer1-plugins-good

%description
Yuntu reads local books and synchronizes reading progress with Legado Web.

%install
mkdir -p "%{buildroot}"
cp -a "%{app_usr}" "%{buildroot}/usr"

%files
%{_bindir}/AwALegado
%{_datadir}/applications/awalegado.desktop
%{_datadir}/icons/hicolor/256x256/apps/awalegado.png
%{_datadir}/doc/awalegado
