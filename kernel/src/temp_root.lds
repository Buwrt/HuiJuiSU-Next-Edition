SECTIONS {
	__patchable_function_entries : { *(__patchable_function_entries) }
	.text : {
		$x.cfi_jt = . + 0x1bc;
	}
}
