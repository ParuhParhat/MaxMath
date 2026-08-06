;;; Maxima -> Android 交叉编译（使用宿主 ECL 作为编译器驱动器）
;;;
;;; 运行方式：在 maxima-<version>/src 目录下执行
;;;   ECL_ANDROID_CMPDEFS=<Android ECL 构建树>/build/cmp/cmpdefs.lsp \
;;;     <宿主 ecl> --load <本文件>
;;;
;;; cmpdefs.lsp 由 Android ECL 的构建生成，内含目标 CC/LD、头文件目录、
;;; 库目录等交叉参数；宿主 ECL 只负责把 Lisp 编译成 C 并驱动 NDK clang。

(defvar *cmpdefs-path*
  (or (ext:getenv "ECL_ANDROID_CMPDEFS")
      (error "ECL_ANDROID_CMPDEFS 未设置")))

(load "maxima-package.lisp")

(compile (intern "MAKE-UNSPECIAL" :maxima)
         '(lambda (s)
            (when (symbolp s)
              (format t "~%;;; Declaring ~A as NOT SPECIAL" s)
              (ffi::c-inline (s) (:object) :object
                             "((#0)->symbol.stype = stp_ordinary, #0)"
                             :one-liner t))))

(load *cmpdefs-path*)
(load "../lisp-utils/defsystem.lisp")
(load "maxima.system")

(funcall (find-symbol "OPERATE-ON-SYSTEM" :make)
         "maxima" :compile :load-source-instead-of-binary t)

(setf (symbol-value (find-symbol "*AUTOCONF-LD-FLAGS*" :maxima)) "")

(build-maxima-lib)
(quit)
